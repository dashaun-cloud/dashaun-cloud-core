package cloud.dashaun.core.intake;

import java.util.List;
import java.util.Map;

import cloud.dashaun.core.DashaunCloudCoreApplication;
import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.publisher.PauseControl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
class CoreActivationIsolationTests {

    private static final String BASE_SHA = "7a9de1267a9de1267a9de1267a9de1267a9de126";

    @Autowired PostgreSQLContainer postgres;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_pause_state").update();
        jdbc.sql("DELETE FROM factory_job_intake").update();
        jdbc.sql("DELETE FROM factory_deliveries").update();
        jdbc.sql("DELETE FROM factory_pr_checks").update();
        jdbc.sql("DELETE FROM factory_repository_merge_locks").update();
        jdbc.sql("DELETE FROM factory_publications").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void provesDisabledRejectionEnabledAuthNoOpReplayPauseAndCatalogRollbackInIsolation() {
        // 1. Isolated configuration with Core disabled (matching main) and Core-only caller: rejects work
        try (ConfigurableApplicationContext disabledCtx = startIsolatedContext(false)) {
            RestClient coreClient = clientFor(disabledCtx, "token-core-only");

            JsonNode projects = json.readTree(coreClient.get().uri("/api/v1/factory/projects")
                    .retrieve().body(String.class)).path("projects");
            assertThat(projects.size()).isEqualTo(1);
            assertThat(projects.get(0).path("domain").asString()).isEqualTo("core.dashaun.cloud");
            assertThat(projects.get(0).path("enabled").asBoolean()).isFalse();

            assertThatThrownBy(() -> coreClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(submitPayload("req-49-disabled-1", "core.dashaun.cloud")))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class)
                    .hasMessageContaining("disabled");

            assertThat(count("factory_jobs")).isZero();
        }

        // 2. Enable Core in isolated configuration: prove auth, denials, no-op replay, and pause
        String jobId;
        try (ConfigurableApplicationContext enabledCtx = startIsolatedContext(true)) {
            RestClient unauthClient = clientFor(enabledCtx, null);
            RestClient coreClient = clientFor(enabledCtx, "token-core-only");
            RestClient otherClient = clientFor(enabledCtx, "token-hugo-only");

            // Unauthenticated rejected (401)
            assertThatThrownBy(() -> unauthClient.get().uri("/api/v1/factory/projects").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.Unauthorized.class);

            // Authenticated Core-only resolution
            JsonNode projects = json.readTree(coreClient.get().uri("/api/v1/factory/projects")
                    .retrieve().body(String.class)).path("projects");
            assertThat(projects.size()).isEqualTo(1);
            assertThat(projects.get(0).path("domain").asString()).isEqualTo("core.dashaun.cloud");
            assertThat(projects.get(0).path("repository").asString()).isEqualTo("dashaun-cloud/dashaun-cloud-core");
            assertThat(projects.get(0).path("publisher").path("type").asString()).isEqualTo("CF_DEPLOY_VERIFIED");
            assertThat(projects.get(0).path("publisher").path("workflow").asString()).isEqualTo("deploy.yml");
            assertThat(projects.get(0).path("enabled").asBoolean()).isTrue();

            // Unauthorized caller (403) and unregistered domain (403) rejected on HTTP and MCP
            assertThatThrownBy(() -> otherClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(submitPayload("req-49-denied-caller", "core.dashaun.cloud")))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.Forbidden.class);

            assertThatThrownBy(() -> coreClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(submitPayload("req-49-denied-repo", "unregistered.example")))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.Forbidden.class);

            assertThatThrownBy(() -> otherClient.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mcpSubmit(10, "req-49-denied-mcp", "core.dashaun.cloud"))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.Forbidden.class);

            // 3. Submit already-satisfied request, record no-op, replay exact ID and semantic repeat
            String createdRaw = coreClient.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mcpSubmit(11, "req-49-noop-1", "core.dashaun.cloud"))
                    .retrieve().body(String.class);
            JsonNode created = json.readTree(createdRaw).path("result").path("structuredContent");
            assertThat(created.path("created").asBoolean()).isTrue();
            assertThat(created.path("noOp").asBoolean()).isFalse();
            jobId = created.path("jobId").asString();

            enabledCtx.getBean(FactoryIntake.class).recordNoOp(jobId, "Already satisfied on pinned revision");

            // Replay exact requestId over HTTP -> 200 OK, same jobId, noOp=true
            JsonNode replayExact = json.readTree(coreClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(submitPayload("req-49-noop-1", "core.dashaun.cloud")))
                    .retrieve().body(String.class));
            assertThat(replayExact.path("jobId").asString()).isEqualTo(jobId);
            assertThat(replayExact.path("created").asBoolean()).isFalse();
            assertThat(replayExact.path("noOp").asBoolean()).isTrue();

            // Semantic repeat with new requestId over MCP -> same jobId, noOp=true
            JsonNode replaySemantic = json.readTree(coreClient.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mcpSubmit(12, "req-49-noop-2", "core.dashaun.cloud"))
                    .retrieve().body(String.class)).path("result").path("structuredContent");
            assertThat(replaySemantic.path("jobId").asString()).isEqualTo(jobId);
            assertThat(replaySemantic.path("created").asBoolean()).isFalse();
            assertThat(replaySemantic.path("noOp").asBoolean()).isTrue();

            // Verify one job, zero PRs, and zero deliveries
            assertThat(count("factory_jobs")).isEqualTo(1L);
            assertThat(count("factory_publications")).isZero();
            assertThat(count("factory_deliveries")).isZero();

            // 4a. Pause intake for core.dashaun.cloud -> rejects new submission over HTTP (503) and MCP (isError=true)
            PauseControl pauseControl = enabledCtx.getBean(PauseControl.class);
            pauseControl.pauseDomain("core.dashaun.cloud", "isolated activation pause test");

            assertThatThrownBy(() -> coreClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "requestId", "req-49-paused-http",
                            "domain", "core.dashaun.cloud",
                            "baseSha", BASE_SHA,
                            "instruction", "New change while paused")))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.ServiceUnavailable.class);

            JsonNode pausedMcp = json.readTree(coreClient.post().uri("/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "jsonrpc", "2.0",
                            "id", 13,
                            "method", "tools/call",
                            "params", Map.of(
                                    "name", "factory_submit",
                                    "arguments", Map.of(
                                            "requestId", "req-49-paused-mcp",
                                            "domain", "core.dashaun.cloud",
                                            "baseSha", BASE_SHA,
                                            "instruction", "New MCP change while paused")))))
                    .retrieve().body(String.class)).path("result");
            assertThat(pausedMcp.path("isError").asBoolean()).isTrue();
            assertThat(count("factory_jobs")).isEqualTo(1L);

            pauseControl.resumeDomain("core.dashaun.cloud");
        }

        // 4b. Restore prior catalog (Core disabled, existing Hugo entry preserved) -> Core rejects work again
        try (ConfigurableApplicationContext rolledBackCtx = startIsolatedContext(false)) {
            RestClient coreClient = clientFor(rolledBackCtx, "token-core-only");
            RestClient hugoClient = clientFor(rolledBackCtx, "token-hugo-only");

            assertThatThrownBy(() -> coreClient.post().uri("/api/v1/factory/jobs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(Map.of(
                            "requestId", "req-49-after-rollback",
                            "domain", "core.dashaun.cloud",
                            "baseSha", BASE_SHA,
                            "instruction", "Change after catalog rollback")))
                    .retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class)
                    .hasMessageContaining("disabled");

            // Prior dashaun.com entry remains enabled and unchanged
            JsonNode hugoProjects = json.readTree(hugoClient.get().uri("/api/v1/factory/projects")
                    .retrieve().body(String.class)).path("projects");
            assertThat(hugoProjects.size()).isEqualTo(1);
            assertThat(hugoProjects.get(0).path("domain").asString()).isEqualTo("dashaun.com");
            assertThat(hugoProjects.get(0).path("repository").asString()).isEqualTo("dashaun/dashaun-hugo-src");
            assertThat(hugoProjects.get(0).path("enabled").asBoolean()).isTrue();

            // Prior no-op job remains readable after rollback, and zero extra jobs/PRs/deliveries exist
            JsonNode status = json.readTree(coreClient.get().uri("/api/v1/factory/jobs/{jobId}", jobId)
                    .retrieve().body(String.class));
            assertThat(status.path("noOp").asBoolean()).isTrue();
            assertThat(count("factory_jobs")).isEqualTo(1L);
            assertThat(count("factory_publications")).isZero();
            assertThat(count("factory_deliveries")).isZero();
        }
    }

    private ConfigurableApplicationContext startIsolatedContext(boolean coreEnabled) {
        return new SpringApplicationBuilder(DashaunCloudCoreApplication.class)
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--factory.catalog.projects[0].domain=dashaun.com",
                        "--factory.catalog.projects[0].repository=dashaun/dashaun-hugo-src",
                        "--factory.catalog.projects[0].default-branch=main",
                        "--factory.catalog.projects[0].build-profile=hugo-extended",
                        "--factory.catalog.projects[0].checks[0]=hugo-build",
                        "--factory.catalog.projects[0].checks[1]=menu-links",
                        "--factory.catalog.projects[0].checks[2]=smoke-http",
                        "--factory.catalog.projects[0].publisher.type=GITHUB_ACTIONS_EXISTING",
                        "--factory.catalog.projects[0].publisher.target=dashaun/dashaun.github.io",
                        "--factory.catalog.projects[0].publisher.workflow=build-and-deploy.yml",
                        "--factory.catalog.projects[0].policy-version=factory-001-v1",
                        "--factory.catalog.projects[0].enabled=true",
                        "--factory.catalog.projects[1].domain=core.dashaun.cloud",
                        "--factory.catalog.projects[1].repository=dashaun-cloud/dashaun-cloud-core",
                        "--factory.catalog.projects[1].default-branch=main",
                        "--factory.catalog.projects[1].build-profile=java25-maven",
                        "--factory.catalog.projects[1].checks[0]=test",
                        "--factory.catalog.projects[1].checks[1]=CodeQL",
                        "--factory.catalog.projects[1].checks[2]=advisor-cloud/verify",
                        "--factory.catalog.projects[1].publisher.type=CF_DEPLOY_VERIFIED",
                        "--factory.catalog.projects[1].publisher.target=dashaun-cloud/prod",
                        "--factory.catalog.projects[1].publisher.workflow=deploy.yml",
                        "--factory.catalog.projects[1].policy-version=factory-003-v1",
                        "--factory.catalog.projects[1].enabled=" + coreEnabled,
                        "--factory.api.callers[0].subject=core-only-caller",
                        "--factory.api.callers[0].token=token-core-only",
                        "--factory.api.callers[0].domains[0]=core.dashaun.cloud",
                        "--factory.api.callers[0].write=true",
                        "--factory.api.callers[1].subject=hugo-only-caller",
                        "--factory.api.callers[1].token=token-hugo-only",
                        "--factory.api.callers[1].domains[0]=dashaun.com",
                        "--factory.api.callers[1].write=true");
    }

    private RestClient clientFor(ConfigurableApplicationContext ctx, String token) {
        int port = Integer.parseInt(ctx.getEnvironment().getRequiredProperty("local.server.port"));
        RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:" + port);
        if (token != null) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return builder.build();
    }

    private Map<String, Object> submitPayload(String requestId, String domain) {
        return Map.of(
                "requestId", requestId,
                "domain", domain,
                "baseSha", BASE_SHA,
                "instruction", "Verify pinned baseline with no changes",
                "allowedPaths", List.of("README.md"));
    }

    private String mcpSubmit(int id, String requestId, String domain) {
        return json.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", id,
                "method", "tools/call",
                "params", Map.of("name", "factory_submit", "arguments", submitPayload(requestId, domain))));
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
