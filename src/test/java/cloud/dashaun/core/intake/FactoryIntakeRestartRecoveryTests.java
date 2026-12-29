package cloud.dashaun.core.intake;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import cloud.dashaun.core.DashaunCloudCoreApplication;
import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryGateway;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.PrRevision;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.delivery.SmokeCheckResult;
import cloud.dashaun.core.delivery.WorkflowRunStatus;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.PatchProposal;
import cloud.dashaun.core.publisher.PrWriteGateway;
import cloud.dashaun.core.publisher.PublicationRecord;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import cloud.dashaun.core.publisher.VerifiedPatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class FactoryIntakeRestartRecoveryTests {

    private static final String BASE_SHA = "1111111111111111111111111111111111111111";
    private static final String HEAD_SHA = "2222222222222222222222222222222222222222";
    private static final String MERGE_SHA = "3333333333333333333333333333333333333333";
    private static final String DIFF = """
            diff --git a/hugo.toml b/hugo.toml
            --- a/hugo.toml
            +++ b/hugo.toml
            @@ -1,2 +1,2 @@
            -weight = 20
            +weight = 30
            """;

    @Autowired PostgreSQLContainer postgres;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_job_intake").update();
        jdbc.sql("DELETE FROM factory_deliveries").update();
        jdbc.sql("DELETE FROM factory_pr_checks").update();
        jdbc.sql("DELETE FROM factory_repository_merge_locks").update();
        jdbc.sql("DELETE FROM factory_publications").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void submitsFromClientADisconnectsRecoversFromClientBAfterRestartWithOneJobAndOneDelivery() {
        String jobId;
        int prPublishCalls;

        // Phase 1: Client A submits over MCP, delivery completes, Client A disconnects, server shuts down
        try (ConfigurableApplicationContext contextA = startServerContext(RestartStubConfiguration.class)) {
            int portA = Integer.parseInt(contextA.getEnvironment().getRequiredProperty("local.server.port"));
            RestClient clientA = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + portA)
                    .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                    .build();

            String initResp = clientA.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize")))
                    .retrieve().body(String.class);
            assertThat(json.readTree(initResp).path("result").path("protocolVersion").asString())
                    .isEqualTo("2025-03-26");

            String submitResp = clientA.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 2,
                            "method", "tools/call",
                            "params", Map.of(
                                    "name", "factory_submit",
                                    "arguments", Map.of(
                                            "requestId", "req-f9-restart-1",
                                            "domain", "dashaun.com",
                                            "baseSha", BASE_SHA,
                                            "instruction", "Swap Posts before Work in hugo.toml",
                                            "allowedPaths", List.of("hugo.toml"))))))
                    .retrieve().body(String.class);
            JsonNode submitContent = json.readTree(submitResp).path("result").path("structuredContent");
            assertThat(submitContent.path("created").asBoolean()).isTrue();
            assertThat(submitContent.path("noOp").asBoolean()).isFalse();
            jobId = submitContent.path("jobId").asString();
            assertThat(jobId).isNotBlank();

            // Simulate factory execution, PR publication, independent checks, merge, and green smoke
            FactoryJobs jobs = contextA.getBean(FactoryJobs.class);
            FactoryIntake intake = contextA.getBean(FactoryIntake.class);
            TrustedPrPublisher publisher = contextA.getBean(TrustedPrPublisher.class);
            SiteDeliveryCoordinator delivery = contextA.getBean(SiteDeliveryCoordinator.class);

            jobs.transition(jobId, JobState.QUEUED, "queued");
            jobs.claimLease(jobId, "dispatcher-opencode", Duration.ofMinutes(5), "cf-task-f9-001");
            jobs.transition(jobId, JobState.VALIDATING, "patch generated");

            PublicationRecord pub = publisher.publish(new PatchProposal(
                    jobId, "factory/f9-nav-swap", BASE_SHA, null, DIFF, Set.of("hugo.toml"),
                    "Swap Posts before Work", "Move Posts before Work", "Verified by clean worker."));
            assertThat(pub.prNumber()).isEqualTo(5);
            intake.recordDiff(jobId, DIFF, List.of("hugo.toml"));

            Instant checkedAt = Instant.now();
            for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
                delivery.recordCheck(new CheckResult(
                        jobId, "dashaun/dashaun-hugo-src", 5, BASE_SHA, HEAD_SHA, check, true, "passed", checkedAt));
            }
            jobs.transition(jobId, JobState.REVIEWING, "checks green");
            jobs.transition(jobId, JobState.MERGING, "merging verified PR");
            delivery.mergeWhenVerified(jobId, 5, BASE_SHA, Duration.ofMinutes(2));
            jobs.transition(jobId, JobState.DEPLOYING, "merged to main");
            DeliveryRecord verified = delivery.observeDeploymentAndSmoke(jobId);
            assertThat(verified.state()).isEqualTo(DeliveryRecord.State.VERIFIED);
            jobs.transition(jobId, JobState.VERIFIED, "smoke passed");
            prPublishCalls = contextA.getBean(CountingPrWriteGateway.class).calls.get();
        }
        assertThat(prPublishCalls).isEqualTo(1);

        // Phase 2: Fresh restarted server context; Client B connects over HTTP + MCP and verifies recovery + no-op repeats
        try (ConfigurableApplicationContext contextB = startServerContext(RestartStubConfiguration.class)) {
            int portB = Integer.parseInt(contextB.getEnvironment().getRequiredProperty("local.server.port"));
            RestClient clientB = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + portB)
                    .defaultHeader("X-Factory-Token", "token-client-b")
                    .build();

            String statusRaw = clientB.get().uri("/api/v1/factory/jobs/{jobId}", jobId)
                    .retrieve().body(String.class);
            JsonNode statusNode = json.readTree(statusRaw);
            assertThat(statusNode.path("jobId").asString()).isEqualTo(jobId);
            assertThat(statusNode.path("state").asString()).isEqualTo("VERIFIED");
            assertThat(statusNode.path("submittedBy").asString()).isEqualTo("client-a");
            assertThat(statusNode.path("publication").path("prNumber").asInt()).isEqualTo(5);
            assertThat(statusNode.path("delivery").path("state").asString()).isEqualTo("VERIFIED");
            assertThat(statusNode.path("delivery").path("smokeStatus").asString()).isEqualTo("PASSED");

            String diffResp = clientB.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 10,
                            "method", "tools/call",
                            "params", Map.of("name", "factory_diff", "arguments", Map.of("jobId", jobId)))))
                    .retrieve().body(String.class);
            JsonNode diffContent = json.readTree(diffResp).path("result").path("structuredContent");
            assertThat(diffContent.path("emptyDiff").asBoolean()).isFalse();
            assertThat(diffContent.path("modifiedPaths").get(0).asString()).isEqualTo("hugo.toml");
            assertThat(diffContent.path("unifiedDiff").asString()).contains("+weight = 30");

            String evidenceResp = clientB.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 11,
                            "method", "tools/call",
                            "params", Map.of("name", "factory_evidence", "arguments", Map.of("jobId", jobId)))))
                    .retrieve().body(String.class);
            JsonNode evidenceContent = json.readTree(evidenceResp).path("result").path("structuredContent");
            assertThat(evidenceContent.path("checks").size()).isEqualTo(3);
            assertThat(evidenceContent.path("delivery").path("mergeCommitSha").asString()).isEqualTo(MERGE_SHA);
            assertThat(evidenceContent.path("delivery").path("workflowRunId").asLong()).isEqualTo(52460806464L);
            assertThat(evidenceContent.path("transitions").size()).isGreaterThanOrEqualTo(6);

            // Client B repeats the same requestId over MCP -> no-op
            String dupReqResp = clientB.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 12,
                            "method", "tools/call",
                            "params", Map.of(
                                    "name", "factory_submit",
                                    "arguments", Map.of(
                                            "requestId", "req-f9-restart-1",
                                            "domain", "dashaun.com",
                                            "baseSha", BASE_SHA,
                                            "instruction", "Swap Posts before Work in hugo.toml")))))
                    .retrieve().body(String.class);
            JsonNode dupReqContent = json.readTree(dupReqResp).path("result").path("structuredContent");
            assertThat(dupReqContent.path("jobId").asString()).isEqualTo(jobId);
            assertThat(dupReqContent.path("created").asBoolean()).isFalse();
            assertThat(dupReqContent.path("noOp").asBoolean()).isTrue();

            // Client B submits a new requestId for the already-verified change -> semantic no-op repeat
            String semanticNoOpRaw = clientB.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "requestId", "req-f9-restart-noop-2",
                            "domain", "dashaun.com",
                            "baseSha", BASE_SHA,
                            "instruction", "Swap Posts before Work in hugo.toml")))
                    .retrieve().body(String.class);
            JsonNode semanticNoOp = json.readTree(semanticNoOpRaw);
            assertThat(semanticNoOp.path("jobId").asString()).isEqualTo(jobId);
            assertThat(semanticNoOp.path("created").asBoolean()).isFalse();
            assertThat(semanticNoOp.path("noOp").asBoolean()).isTrue();

            String historyResp = clientB.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 13,
                            "method", "tools/call",
                            "params", Map.of("name", "factory_history", "arguments", Map.of("domain", "dashaun.com")))))
                    .retrieve().body(String.class);
            JsonNode historyJobs = json.readTree(historyResp).path("result").path("structuredContent").path("jobs");
            assertThat(historyJobs.size()).isEqualTo(1);
            assertThat(historyJobs.get(0).path("jobId").asString()).isEqualTo(jobId);
        }

        // Verify exactly one durable job, one publication, and one delivery in PostgreSQL
        assertThat(jdbc.sql("SELECT count(*) FROM factory_jobs").query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT count(*) FROM factory_publications").query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT count(*) FROM factory_deliveries").query(Long.class).single()).isEqualTo(1L);
    }

    private ConfigurableApplicationContext startServerContext(Class<?> extraConfig) {
        return new SpringApplicationBuilder(DashaunCloudCoreApplication.class, extraConfig)
                .properties(
                        "server.port=0",
                        "spring.datasource.url=" + postgres.getJdbcUrl(),
                        "spring.datasource.username=" + postgres.getUsername(),
                        "spring.datasource.password=" + postgres.getPassword(),
                        "factory.catalog.projects[0].domain=dashaun.com",
                        "factory.catalog.projects[0].repository=dashaun/dashaun-hugo-src",
                        "factory.catalog.projects[0].default-branch=main",
                        "factory.catalog.projects[0].build-profile=hugo-extended",
                        "factory.catalog.projects[0].checks[0]=hugo-build",
                        "factory.catalog.projects[0].checks[1]=menu-links",
                        "factory.catalog.projects[0].checks[2]=smoke-http",
                        "factory.catalog.projects[0].publisher.type=GITHUB_ACTIONS_EXISTING",
                        "factory.catalog.projects[0].publisher.target=dashaun/dashaun.github.io",
                        "factory.catalog.projects[0].publisher.workflow=Build and Deploy",
                        "factory.catalog.projects[0].policy-version=factory-002-v1",
                        "factory.catalog.projects[0].enabled=true",
                        "factory.api.callers[0].subject=client-a",
                        "factory.api.callers[0].token=token-client-a",
                        "factory.api.callers[0].domains[0]=dashaun.com",
                        "factory.api.callers[0].write=true",
                        "factory.api.callers[1].subject=client-b",
                        "factory.api.callers[1].token=token-client-b",
                        "factory.api.callers[1].domains[0]=dashaun.com",
                        "factory.api.callers[1].write=true")
                .run();
    }

    static class CountingPrWriteGateway implements PrWriteGateway {

        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Optional<String> currentBranchHeadSha(String repository, String branch, ScopedInstallationToken token) {
            return Optional.empty();
        }

        @Override
        public CreatedPr applySingleCommitAndOpenPr(
                VerifiedPatch verifiedPatch, PatchProposal proposal, ScopedInstallationToken token) {
            calls.incrementAndGet();
            return new CreatedPr(HEAD_SHA, 5, "https://github.com/" + verifiedPatch.repository() + "/pull/5");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RestartStubConfiguration {

        @Bean
        @Primary
        GitHubAppTokenBroker stubTokenBroker() {
            return new GitHubAppTokenBroker() {
                @Override
                public ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope) {
                    return new ScopedInstallationToken("ghs_restart_fixture", repository, scope,
                            scope.permissions(), Instant.now().plusSeconds(3600));
                }

                @Override
                public void revokeToken(String token) {
                }
            };
        }

        @Bean
        @Primary
        CountingPrWriteGateway countingPrWriteGateway() {
            return new CountingPrWriteGateway();
        }

        @Bean
        @Primary
        DeliveryGateway stubDeliveryGateway() {
            return new DeliveryGateway() {
                @Override
                public PrRevision fetchPrRevision(String repository, int prNumber) {
                    return new PrRevision(prNumber, BASE_SHA, HEAD_SHA, true);
                }

                @Override
                public String mergePr(String repository, int prNumber, String expectedHeadSha) {
                    return MERGE_SHA;
                }

                @Override
                public Optional<WorkflowRunStatus> findWorkflowRun(String repository, String workflowName, String headSha) {
                    return Optional.of(new WorkflowRunStatus(
                            52460806464L,
                            workflowName,
                            MERGE_SHA,
                            "completed",
                            "success",
                            "https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464"));
                }

                @Override
                public SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery) {
                    return new SmokeCheckResult(true, 200, "https://dashaun.com/ returned 200 with Posts before Work", Instant.now());
                }

                @Override
                public String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason) {
                    throw new UnsupportedOperationException("Rollback not expected in green path");
                }
            };
        }
    }
}
