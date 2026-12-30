package cloud.dashaun.core.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import cloud.dashaun.core.DashaunCloudCoreApplication;
import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.dispatch.DispatchMessage.DispatchMode;
import cloud.dashaun.core.dispatch.DispatchMessage.Status;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;
import cloud.dashaun.core.dispatch.FactoryDispatcher.DispatchRequest;
import cloud.dashaun.core.dispatch.FactoryDispatcher.FlushSummary;
import cloud.dashaun.core.dispatch.FactoryDispatcher.ProcessOutcome;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobSubmission;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {
        "factory.dispatch.broker.enabled=true",
        "factory.dispatch.broker.require-isolated-vhost=true",
        "factory.dispatch.retry-backoff=0s",
        "factory.dispatch.lease-duration=5s",
        "spring.rabbitmq.listener.simple.auto-startup=true"
})
@Import({ PostgresTestConfiguration.class, FactoryRabbitDispatchTests.RabbitStubConfiguration.class })
class FactoryRabbitDispatchTests {

    private static final String BASE_SHA = "abcdef0123456789abcdef0123456789abcdef01";
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4-alpine");

    @BeforeAll
    static void startIsolatedRabbitBroker() throws Exception {
        RABBIT.start();
        execOk("rabbitmqctl", "add_vhost", "/factory");
        execOk("rabbitmqctl", "add_user", "factory-dispatcher", "factory-secret");
        execOk("rabbitmqctl", "set_permissions", "-p", "/factory", "factory-dispatcher", ".*", ".*", ".*");
    }

    @AfterAll
    static void stopIsolatedRabbitBroker() {
        RABBIT.stop();
    }

    private static void execOk(String... cmd) throws Exception {
        var result = RABBIT.execInContainer(cmd);
        assertThat(result.getExitCode())
                .withFailMessage("Command %s failed: %s %s", List.of(cmd), result.getStdout(), result.getStderr())
                .isZero();
    }

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.virtual-host", () -> "/factory");
        registry.add("spring.rabbitmq.username", () -> "factory-dispatcher");
        registry.add("spring.rabbitmq.password", () -> "factory-secret");
    }

    @Autowired FactoryDispatcher dispatcher;
    @Autowired FactoryJobs jobs;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitStubExecutor executor;
    @Autowired PostgreSQLContainer postgres;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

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
    void provesIsolatedVhostOutboxDeliveryDeduplicationAndRealDeadLetterQueue() {
        BrokerIsolationStatus isolation = dispatcher.checkBrokerIsolation();
        assertThat(isolation.brokerEnabled()).isTrue();
        assertThat(isolation.isolated()).isTrue();
        assertThat(isolation.vhost()).isEqualTo("/factory");
        assertThat(isolation.username()).isEqualTo("factory-dispatcher");

        // 1. Outbox -> RabbitMQ isolated /factory vhost -> consumer -> durable dedupe
        FactoryJob okJob = submitJob("req-f12-rmq-ok");
        DispatchMessage okMsg = dispatcher.enqueue(new DispatchRequest(
                "dedupe-rmq-ok", okJob.id(), SpecialistRole.CODER,
                "factory.workspace.requested.v1", "corr-rmq-1", Map.of("file", "hugo.toml"), 3)).message();

        FlushSummary flushed = dispatcher.flushOutbox(10);
        assertThat(flushed.publishedToBroker()).isEqualTo(1);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            DispatchMessage done = dispatcher.findById(okMsg.id()).orElseThrow();
            assertThat(done.status()).isEqualTo(Status.COMPLETED);
            assertThat(done.dispatchMode()).isEqualTo(DispatchMode.RABBITMQ);
        });
        assertThat(executor.executionsFor(okMsg.id())).isEqualTo(1);

        // Redelivering the exact same message ID must be deduplicated with zero extra execution
        assertThat(dispatcher.processMessage(okMsg.id(), "redelivery-worker").outcome())
                .isEqualTo(ProcessOutcome.DEDUPLICATED);
        assertThat(executor.executionsFor(okMsg.id())).isEqualTo(1);

        // 2. Exhausted retry limit routes dead-letter payload into real RabbitMQ factory.specialist.dlq
        FactoryJob dlqJob = submitJob("req-f12-rmq-dlq");
        DispatchMessage dlqMsg = dispatcher.enqueue(new DispatchRequest(
                "dedupe-rmq-dlq", dlqJob.id(), SpecialistRole.TESTER,
                "factory.workspace.requested.v1", "corr-rmq-2", Map.of("check", "smoke"), 1)).message();
        executor.failAttempts(dlqMsg.id(), 5);

        dispatcher.flushOutbox(10);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            DispatchMessage failed = dispatcher.findById(dlqMsg.id()).orElseThrow();
            assertThat(failed.status()).isEqualTo(Status.DEAD_LETTERED);
            assertThat(failed.attempts()).isEqualTo(1);
        });

        Message dlqPayload = rabbitTemplate.receive("factory.specialist.dlq", 5000);
        assertThat(dlqPayload).isNotNull();
        assertThat(json.readTree(dlqPayload.getBody()).path("outboxId").asString()).isEqualTo(dlqMsg.id());
    }

    @Test
    void refusesSharedDefaultVhostAndFallsBackToDirectDispatchWithoutDuplicateWork() {
        // Boot a context pointing at shared vhost "/" + user "kansei" (mirroring musubi's unisolated binding)
        try (ConfigurableApplicationContext unisolated = new SpringApplicationBuilder(
                DashaunCloudCoreApplication.class, RabbitStubConfiguration.class)
                .properties(
                        "server.port=0",
                        "spring.datasource.url=" + postgres.getJdbcUrl(),
                        "spring.datasource.username=" + postgres.getUsername(),
                        "spring.datasource.password=" + postgres.getPassword(),
                        "factory.dispatch.broker.enabled=true",
                        "factory.dispatch.broker.require-isolated-vhost=true",
                        "spring.rabbitmq.host=" + RABBIT.getHost(),
                        "spring.rabbitmq.port=" + RABBIT.getAmqpPort(),
                        "spring.rabbitmq.virtual-host=/",
                        "spring.rabbitmq.username=kansei",
                        "spring.rabbitmq.password=shared-pass",
                        "spring.rabbitmq.listener.simple.auto-startup=false")
                .run()) {
            FactoryDispatcher guarded = unisolated.getBean(FactoryDispatcher.class);
            FactoryJobs ctxJobs = unisolated.getBean(FactoryJobs.class);
            RabbitStubExecutor ctxExec = unisolated.getBean(RabbitStubExecutor.class);

            BrokerIsolationStatus status = guarded.checkBrokerIsolation();
            assertThat(status.brokerEnabled()).isTrue();
            assertThat(status.isolated()).isFalse();
            assertThat(status.reason()).contains("not isolated");

            FactoryJob job = ctxJobs.submit(new JobSubmission(
                    "req-f12-fallback-1", "dashaun.com", BASE_SHA,
                    new JobPolicy("factory-003-v1", "opencode", 2, 300, List.of("hugo.toml"), 3))).job();
            DispatchMessage msg = guarded.enqueue(new DispatchRequest(
                    "dedupe-fallback-1", job.id(), SpecialistRole.PLANNER,
                    "factory.workspace.requested.v1", "corr-fb-1", Map.of(), 2)).message();

            FlushSummary flush = guarded.flushOutbox(10);
            assertThat(flush.publishedToBroker()).isZero();
            assertThat(flush.executedDirectly()).isEqualTo(1);
            assertThat(ctxExec.executionsFor(msg.id())).isEqualTo(1);

            // Re-processing later via RabbitMQ worker must deduplicate cleanly
            assertThat(dispatcher.processMessage(msg.id(), "rabbitmq-worker").outcome())
                    .isEqualTo(ProcessOutcome.DEDUPLICATED);
            assertThat(executor.executionsFor(msg.id())).isZero();
        }
    }

    private FactoryJob submitJob(String requestId) {
        JobPolicy policy = new JobPolicy("factory-003-v1", "opencode", 2, 300, List.of("hugo.toml"), 3);
        return jobs.submit(new JobSubmission(requestId, "dashaun.com", BASE_SHA, policy)).job();
    }

    static class RabbitStubExecutor implements SpecialistExecutor {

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
                throw new IllegalStateException("Simulated RabbitMQ specialist failure on attempt " + attempt);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RabbitStubConfiguration {

        @Bean
        @Primary
        RabbitStubExecutor rabbitStubExecutor() {
            return new RabbitStubExecutor();
        }
    }
}
