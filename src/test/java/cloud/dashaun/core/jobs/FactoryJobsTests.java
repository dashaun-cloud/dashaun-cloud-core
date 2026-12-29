package cloud.dashaun.core.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import cloud.dashaun.core.DashaunCloudCoreApplication;
import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.catalog.ProjectNotAllowedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class FactoryJobsTests {

    private static final String BASE_SHA = "0123456789abcdef0123456789abcdef01234567";

    @Autowired FactoryJobs jobs;
    @Autowired JdbcClient jdbc;
    @Autowired PostgreSQLContainer postgres;

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void persistsResolvedProjectAndDurableJobContract() {
        JobPolicy policy = defaultPolicy(2);
        SubmitResult result = jobs.submit(new JobSubmission("req-contract-1", "DASHAUN.COM.", BASE_SHA, policy));

        assertThat(result.created()).isTrue();
        FactoryJob job = result.job();
        assertThat(job.requestId()).isEqualTo("req-contract-1");
        assertThat(job.domain()).isEqualTo("dashaun.com");
        assertThat(job.repository()).isEqualTo("dashaun/dashaun-hugo-src");
        assertThat(job.buildProfile()).isEqualTo("hugo-extended");
        assertThat(job.checks()).containsExactly("hugo-build", "menu-links", "smoke-http");
        assertThat(job.publisher().type()).isEqualTo(ProjectEntry.PublisherType.GITHUB_ACTIONS_EXISTING);
        assertThat(job.publisher().workflow()).isEqualTo("build-and-deploy.yml");
        assertThat(job.baseSha()).isEqualTo(BASE_SHA);
        assertThat(job.attempt()).isEqualTo(1);
        assertThat(job.policy()).isEqualTo(policy);
        assertThat(job.state()).isEqualTo(JobState.RECEIVED);

        assertThat(jobs.findById(job.id())).contains(job);
        assertThat(jobs.transitions(job.id()))
                .singleElement()
                .satisfies(t -> {
                    assertThat(t.attempt()).isEqualTo(1);
                    assertThat(t.fromState()).isNull();
                    assertThat(t.toState()).isEqualTo(JobState.RECEIVED);
                });
    }

    @Test
    void rejectsUnallowlistedDomainBeforeWritingDatabase() {
        assertThatThrownBy(() -> jobs.submit(
                new JobSubmission("req-denied-1", "evil.example", BASE_SHA, defaultPolicy(1))))
                .isInstanceOf(ProjectNotAllowedException.class);

        assertThat(jobCount()).isZero();
    }

    @Test
    void deduplicatesSequentialAndConcurrentSubmissionsByRequestId() throws Exception {
        JobSubmission submission = new JobSubmission("req-dup-1", "dashaun.com", BASE_SHA, defaultPolicy(2));
        SubmitResult first = jobs.submit(submission);
        SubmitResult second = jobs.submit(new JobSubmission("req-dup-1", "dashaun.com",
                "fedcba9876543210fedcba9876543210fedcba98", defaultPolicy(3)));

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.job().id()).isEqualTo(first.job().id());
        assertThat(second.job().baseSha()).isEqualTo(BASE_SHA);
        assertThat(jobCount()).isEqualTo(1L);

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<SubmitResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<SubmitResult> task = () -> {
                    ready.countDown();
                    start.await();
                    return jobs.submit(new JobSubmission("req-dup-concurrent", "dashaun.com", BASE_SHA, defaultPolicy(2)));
                };
                futures.add(pool.submit(task));
            }
            ready.await();
            start.countDown();

            List<SubmitResult> results = new ArrayList<>();
            for (Future<SubmitResult> future : futures) {
                results.add(future.get());
            }
            assertThat(results.stream().filter(SubmitResult::created).count()).isEqualTo(1L);
            assertThat(results.stream().map(r -> r.job().id()).distinct()).hasSize(1);
            assertThat(jobCount()).isEqualTo(2L);
        }
    }

    @Test
    void survivesRestartAndAllowsReclaimingExpiredLeases() {
        FactoryJob queued = jobs.submit(new JobSubmission("req-restart-queued", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        queued = jobs.transition(queued.id(), JobState.QUEUED, "ready for dispatch");

        FactoryJob running = jobs.submit(new JobSubmission("req-restart-running", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        running = jobs.transition(running.id(), JobState.QUEUED, "ready for dispatch");
        running = jobs.claimLease(running.id(), "dispatcher-a", Duration.ofMillis(150), "cf-task-guid-001");

        FactoryJob cancelled = jobs.submit(new JobSubmission("req-restart-cancelled", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        cancelled = jobs.requestCancellation(cancelled.id(), "user stopped before dispatch");

        Instant leaseExpiry = running.leaseExpiresAt();
        assertThat(leaseExpiry).isNotNull();
        await().atMost(Duration.ofSeconds(5)).until(() -> Instant.now().isAfter(leaseExpiry));

        try (ConfigurableApplicationContext restarted = new SpringApplicationBuilder(DashaunCloudCoreApplication.class)
                .properties(
                        "server.port=0",
                        "spring.docker.compose.enabled=false",
                        "spring.datasource.url=" + postgres.getJdbcUrl(),
                        "spring.datasource.username=" + postgres.getUsername(),
                        "spring.datasource.password=" + postgres.getPassword(),
                        "dtrack.reconcile.enabled=false")
                .run()) {

            FactoryJobs restartedJobs = restarted.getBean(FactoryJobs.class);

            SubmitResult dupAfterRestart = restartedJobs.submit(
                    new JobSubmission("req-restart-queued", "dashaun.com", BASE_SHA, defaultPolicy(2)));
            assertThat(dupAfterRestart.created()).isFalse();
            assertThat(dupAfterRestart.job().id()).isEqualTo(queued.id());
            assertThat(dupAfterRestart.job().state()).isEqualTo(JobState.QUEUED);

            assertThat(restartedJobs.findById(cancelled.id()))
                    .get()
                    .extracting(FactoryJob::state, FactoryJob::cancelRequested, FactoryJob::cancellationReason)
                    .containsExactly(JobState.CANCELLED, true, "user stopped before dispatch");

            List<FactoryJob> active = restartedJobs.findActive();
            assertThat(active).extracting(FactoryJob::id).containsExactlyInAnyOrder(queued.id(), running.id());

            List<FactoryJob> recoverable = restartedJobs.findRecoverableAfterRestart(Instant.now());
            assertThat(recoverable).extracting(FactoryJob::id).containsExactlyInAnyOrder(queued.id(), running.id());

            FactoryJob reclaimed = restartedJobs.claimLease(running.id(), "dispatcher-b", Duration.ofSeconds(30), "cf-task-guid-002");
            assertThat(reclaimed.leaseOwner()).isEqualTo("dispatcher-b");
            assertThat(reclaimed.cfTaskGuid()).isEqualTo("cf-task-guid-002");
            assertThat(reclaimed.state()).isEqualTo(JobState.RUNNING);
            assertThat(restartedJobs.transitions(running.id()))
                    .extracting(JobTransition::reason)
                    .contains("lease reclaimed by dispatcher-b");
        }
    }

    @Test
    void supportsImmediateQueuedCancellationInFlightCancellationAndTerminalGuard() {
        FactoryJob queued = jobs.submit(new JobSubmission("req-cancel-queued", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        queued = jobs.transition(queued.id(), JobState.QUEUED, "queued");
        FactoryJob cancelled = jobs.requestCancellation(queued.id(), "operator cancelled");
        assertThat(cancelled.state()).isEqualTo(JobState.CANCELLED);
        assertThat(cancelled.cancelRequested()).isTrue();
        assertThat(cancelled.cancellationReason()).isEqualTo("operator cancelled");

        assertThat(jobs.requestCancellation(queued.id(), "duplicate cancel").version()).isEqualTo(cancelled.version());

        FactoryJob running = jobs.submit(new JobSubmission("req-cancel-running", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        running = jobs.transition(running.id(), JobState.QUEUED, "queued");
        running = jobs.claimLease(running.id(), "dispatcher-a", Duration.ofSeconds(60), "cf-task-cancel-1");

        FactoryJob marked = jobs.requestCancellation(running.id(), "timeout exceeded");
        assertThat(marked.state()).isEqualTo(JobState.RUNNING);
        assertThat(marked.cancelRequested()).isTrue();

        assertThatThrownBy(() -> jobs.transition(marked.id(), JobState.VALIDATING, "should fail"))
                .isInstanceOf(InvalidJobTransitionException.class)
                .hasMessageContaining("cancellation requested");

        FactoryJob finalized = jobs.transition(marked.id(), JobState.CANCELLED, "CF task terminated");
        assertThat(finalized.state()).isEqualTo(JobState.CANCELLED);
        assertThat(finalized.leaseOwner()).isNull();

        FactoryJob verified = jobs.submit(new JobSubmission("req-verified-1", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        verified = jobs.transition(verified.id(), JobState.QUEUED, "queued");
        verified = jobs.claimLease(verified.id(), "dispatcher-a", Duration.ofSeconds(60), "cf-task-ok-1");
        verified = jobs.transition(verified.id(), JobState.VALIDATING, "patch ready");
        verified = jobs.transition(verified.id(), JobState.REVIEWING, "checks green");
        verified = jobs.transition(verified.id(), JobState.MERGING, "approved");
        verified = jobs.transition(verified.id(), JobState.DEPLOYING, "merged");
        verified = jobs.transition(verified.id(), JobState.VERIFIED, "smoke passed");

        String verifiedId = verified.id();
        assertThatThrownBy(() -> jobs.requestCancellation(verifiedId, "too late"))
                .isInstanceOf(InvalidJobTransitionException.class);
    }

    @Test
    void incrementsAttemptsOnRetryAndQuarantinesWhenBudgetExhausted() {
        FactoryJob job = jobs.submit(new JobSubmission("req-retry-1", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        job = jobs.transition(job.id(), JobState.QUEUED, "queued");
        job = jobs.claimLease(job.id(), "dispatcher-a", Duration.ofSeconds(30), "cf-task-a1");
        job = jobs.transition(job.id(), JobState.RETRY_PENDING, "transient gateway timeout");
        assertThat(job.leaseOwner()).isNull();

        job = jobs.startNextAttempt(job.id(), "retry after transient error");
        assertThat(job.attempt()).isEqualTo(2);
        assertThat(job.state()).isEqualTo(JobState.QUEUED);
        assertThat(job.cfTaskGuid()).isNull();

        job = jobs.claimLease(job.id(), "dispatcher-a", Duration.ofSeconds(30), "cf-task-a2");
        job = jobs.transition(job.id(), JobState.RETRY_PENDING, "second failure");

        job = jobs.startNextAttempt(job.id(), "attempt budget check");
        assertThat(job.attempt()).isEqualTo(2);
        assertThat(job.state()).isEqualTo(JobState.QUARANTINED);
    }

    @Test
    void listsRecentJobsNewestFirstWithOptionalDomainFilter() {
        FactoryJob first = jobs.submit(new JobSubmission("req-history-1", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();
        FactoryJob second = jobs.submit(new JobSubmission("req-history-2", "dashaun.com", BASE_SHA, defaultPolicy(2))).job();

        assertThat(jobs.findRecent(null, 10)).extracting(FactoryJob::id).containsExactly(second.id(), first.id());
        assertThat(jobs.findRecent("DASHAUN.COM.", 1)).extracting(FactoryJob::id).containsExactly(second.id());
        assertThat(jobs.findRecent("other.example", 10)).isEmpty();
        assertThatThrownBy(() -> jobs.findRecent(null, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.findRecent(null, 201)).isInstanceOf(IllegalArgumentException.class);
    }

    private long jobCount() {
        return jdbc.sql("SELECT count(*) FROM factory_jobs").query(Long.class).single();
    }

    private static JobPolicy defaultPolicy(int maxAttempts) {
        return new JobPolicy(
                "factory-001-v1",
                "opencode",
                maxAttempts,
                300,
                List.of("config/_default/menus.toml"),
                3);
    }
}
