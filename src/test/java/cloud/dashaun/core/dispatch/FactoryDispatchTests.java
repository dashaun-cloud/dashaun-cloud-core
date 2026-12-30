package cloud.dashaun.core.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.dispatch.DispatchMessage.DispatchMode;
import cloud.dashaun.core.dispatch.DispatchMessage.Status;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;
import cloud.dashaun.core.dispatch.FactoryDispatcher.DispatchRequest;
import cloud.dashaun.core.dispatch.FactoryDispatcher.EnqueueResult;
import cloud.dashaun.core.dispatch.FactoryDispatcher.FlushSummary;
import cloud.dashaun.core.dispatch.FactoryDispatcher.ProcessOutcome;
import cloud.dashaun.core.dispatch.FactoryDispatcher.ProcessResult;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobSubmission;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "factory.dispatch.broker.enabled=false",
        "factory.dispatch.retry-backoff=0s",
        "factory.dispatch.lease-duration=2s"
})
@Import({ PostgresTestConfiguration.class, FactoryDispatchTests.StubExecutorConfiguration.class })
class FactoryDispatchTests {

    private static final String BASE_SHA = "0123456789abcdef0123456789abcdef01234567";

    @Autowired FactoryDispatcher dispatcher;
    @Autowired FactoryJobs jobs;
    @Autowired RecordingSpecialistExecutor executor;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void resetExecutor() {
        executor.reset();
    }

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_dispatch_dedupe").update();
        jdbc.sql("DELETE FROM factory_dispatch_outbox").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void fallsBackToDirectDispatchAndDeduplicatesAtEnqueueAndConsumerWithoutDuplicateWork() {
        BrokerIsolationStatus isolation = dispatcher.checkBrokerIsolation();
        assertThat(isolation.brokerEnabled()).isFalse();
        assertThat(isolation.isolated()).isFalse();

        FactoryJob job = submitJob("req-f12-direct-1");
        DispatchRequest req = new DispatchRequest(
                "dedupe-direct-1", job.id(), SpecialistRole.CODER,
                "factory.workspace.requested.v1", "corr-1", Map.of("target", "hugo.toml"), 3);

        EnqueueResult first = dispatcher.enqueue(req);
        EnqueueResult duplicate = dispatcher.enqueue(req);
        assertThat(first.created()).isTrue();
        assertThat(duplicate.created()).isFalse();
        assertThat(duplicate.message().id()).isEqualTo(first.message().id());

        FlushSummary summary = dispatcher.flushOutbox(10);
        assertThat(summary.publishedToBroker()).isZero();
        assertThat(summary.executedDirectly()).isEqualTo(1);
        assertThat(executor.executionsFor(first.message().id())).isEqualTo(1);

        // Simulated redelivery after direct completion must deduplicate with zero extra work
        ProcessResult redelivered = dispatcher.processMessage(first.message().id(), "late-rabbit-worker");
        assertThat(redelivered.outcome()).isEqualTo(ProcessOutcome.DEDUPLICATED);
        assertThat(executor.executionsFor(first.message().id())).isEqualTo(1);

        DispatchMessage completed = dispatcher.findById(first.message().id()).orElseThrow();
        assertThat(completed.dispatchMode()).isEqualTo(DispatchMode.DIRECT);
        assertThat(completed.status()).isEqualTo(Status.COMPLETED);
    }

    @Test
    void enforcesBoundedRetryLimitsDeadLettersAndSupportsExplicitReplay() {
        FactoryJob job = submitJob("req-f12-retry-1");
        DispatchMessage msg = dispatcher.enqueue(new DispatchRequest(
                "dedupe-retry-1", job.id(), SpecialistRole.TESTER,
                "factory.workspace.requested.v1", "corr-2", Map.of("check", "hugo-build"), 2)).message();

        // Fail first two attempts to exhaust maxAttempts=2
        executor.failAttempts(msg.id(), 2);

        FlushSummary attempt1 = dispatcher.flushOutbox(10);
        assertThat(attempt1.executedDirectly()).isEqualTo(1);
        DispatchMessage afterFirst = dispatcher.findById(msg.id()).orElseThrow();
        assertThat(afterFirst.status()).isEqualTo(Status.RETRY_SCHEDULED);
        assertThat(afterFirst.attempts()).isEqualTo(1);

        FlushSummary attempt2 = dispatcher.flushOutbox(10);
        assertThat(attempt2.deadLettered()).isEqualTo(1);
        DispatchMessage deadLettered = dispatcher.findById(msg.id()).orElseThrow();
        assertThat(deadLettered.status()).isEqualTo(Status.DEAD_LETTERED);
        assertThat(deadLettered.attempts()).isEqualTo(2);
        assertThat(executor.executionsFor(msg.id())).isEqualTo(2);

        // Further flush does not spin on dead-lettered messages
        FlushSummary idle = dispatcher.flushOutbox(10);
        assertThat(idle.executedDirectly()).isZero();
        assertThat(executor.executionsFor(msg.id())).isEqualTo(2);

        // Explicit replay grants 1 bounded attempt and succeeds
        DispatchMessage replayed = dispatcher.replayDeadLettered(msg.id(), 1);
        assertThat(replayed.status()).isEqualTo(Status.PENDING);
        assertThat(replayed.maxAttempts()).isEqualTo(3);

        FlushSummary recovered = dispatcher.flushOutbox(10);
        assertThat(recovered.executedDirectly()).isEqualTo(1);
        assertThat(dispatcher.findById(msg.id()).orElseThrow().status()).isEqualTo(Status.COMPLETED);
        assertThat(executor.executionsFor(msg.id())).isEqualTo(3);
    }

    @Test
    void reclaimsExpiredLeaseAndReplaysWorkAfterWorkerLoss() {
        FactoryJob job = submitJob("req-f12-worker-loss");
        DispatchMessage msg = dispatcher.enqueue(new DispatchRequest(
                "dedupe-worker-loss", job.id(), SpecialistRole.REVIEWER,
                "factory.workspace.requested.v1", "corr-3", Map.of("pr", 5), 3)).message();

        // Simulate worker crash leaving row IN_FLIGHT with an expired lease
        Instant past = Instant.now().minus(Duration.ofMinutes(2));
        jdbc.sql("""
                UPDATE factory_dispatch_outbox
                SET status = 'IN_FLIGHT', attempts = 1, worker_id = 'crashed-worker-1',
                    lease_expires_at = :expired, updated_at = :expired
                WHERE id = :id
                """)
                .param("expired", past.atOffset(ZoneOffset.UTC))
                .param("id", msg.id())
                .update();

        int reclaimed = dispatcher.reclaimExpiredLeases(Instant.now());
        assertThat(reclaimed).isEqualTo(1);
        DispatchMessage scheduled = dispatcher.findById(msg.id()).orElseThrow();
        assertThat(scheduled.status()).isEqualTo(Status.RETRY_SCHEDULED);
        assertThat(scheduled.workerId()).isNull();

        FlushSummary replayed = dispatcher.flushOutbox(10);
        assertThat(replayed.executedDirectly()).isEqualTo(1);
        assertThat(dispatcher.findById(msg.id()).orElseThrow().status()).isEqualTo(Status.COMPLETED);
        assertThat(executor.executionsFor(msg.id())).isEqualTo(1);
    }

    private FactoryJob submitJob(String requestId) {
        JobPolicy policy = new JobPolicy("factory-003-v1", "opencode", 2, 300, List.of("hugo.toml"), 3);
        return jobs.submit(new JobSubmission(requestId, "dashaun.com", BASE_SHA, policy)).job();
    }

    static class RecordingSpecialistExecutor implements SpecialistExecutor {

        private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> failuresRemaining = new ConcurrentHashMap<>();

        void reset() {
            counts.clear();
            failuresRemaining.clear();
        }

        void failAttempts(String outboxId, int count) {
            failuresRemaining.put(outboxId, new AtomicInteger(count));
        }

        int executionsFor(String outboxId) {
            return counts.getOrDefault(outboxId, new AtomicInteger()).get();
        }

        @Override
        public void execute(DispatchMessage message, int attempt) {
            counts.computeIfAbsent(message.id(), k -> new AtomicInteger()).incrementAndGet();
            AtomicInteger fail = failuresRemaining.get(message.id());
            if (fail != null && fail.getAndDecrement() > 0) {
                throw new IllegalStateException("Simulated specialist failure on attempt " + attempt);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubExecutorConfiguration {

        @Bean
        @Primary
        RecordingSpecialistExecutor recordingSpecialistExecutor() {
            return new RecordingSpecialistExecutor();
        }
    }
}
