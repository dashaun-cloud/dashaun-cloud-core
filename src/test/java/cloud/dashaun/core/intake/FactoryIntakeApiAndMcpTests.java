package cloud.dashaun.core.intake;

import java.util.List;
import java.util.Map;

import cloud.dashaun.core.PostgresTestConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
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
        "factory.catalog.projects[1].domain=core.dashaun.cloud",
        "factory.catalog.projects[1].repository=dashaun-cloud/dashaun-cloud-core",
        "factory.catalog.projects[1].default-branch=main",
        "factory.catalog.projects[1].build-profile=maven-java25",
        "factory.catalog.projects[1].checks[0]=maven-verify",
        "factory.catalog.projects[1].publisher.type=CF_DEPLOY_VERIFIED",
        "factory.catalog.projects[1].publisher.target=dashaun-cloud/prod",
        "factory.catalog.projects[1].policy-version=factory-002-v1",
        "factory.catalog.projects[1].enabled=true",
        "factory.api.callers[0].subject=client-a",
        "factory.api.callers[0].token=token-client-a",
        "factory.api.callers[0].domains[0]=dashaun.com",
        "factory.api.callers[0].write=true",
        "factory.api.callers[1].subject=client-readonly",
        "factory.api.callers[1].token=token-readonly",
        "factory.api.callers[1].domains[0]=dashaun.com",
        "factory.api.callers[1].write=false",
        "factory.api.callers[2].subject=client-core",
        "factory.api.callers[2].token=token-core",
        "factory.api.callers[2].domains[0]=core.dashaun.cloud",
        "factory.api.callers[2].write=true"
})
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
class FactoryIntakeApiAndMcpTests {

    private static final String BASE_SHA = "0123456789abcdef0123456789abcdef01234567";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired FactoryIntake intake;
    @Autowired JdbcClient jdbc;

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
    void rejectsUnauthenticatedAndInvalidTokensOnHttpAndMcp() throws Exception {
        mvc.perform(get("/api/v1/factory/projects"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(HttpHeaders.WWW_AUTHENTICATE));

        mvc.perform(get("/api/v1/factory/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/mcp")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"))))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/mcp")
                        .header("X-Factory-Token", "wrong-token")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesPerProjectReadAndWriteAuthorizationOnHttpAndMcp() throws Exception {
        String dashaunSubmit = mvc.perform(post("/api/v1/factory/jobs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "req-auth-dashaun",
                                "domain", "dashaun.com",
                                "baseSha", BASE_SHA,
                                "instruction", "Swap Posts before Work"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String dashaunJobId = json.readTree(dashaunSubmit).path("jobId").asString();

        String coreSubmit = mvc.perform(post("/api/v1/factory/jobs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-core")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "req-auth-core",
                                "domain", "core.dashaun.cloud",
                                "baseSha", BASE_SHA,
                                "instruction", "Update health probe"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String coreJobId = json.readTree(coreSubmit).path("jobId").asString();

        // Read-only caller can inspect dashaun.com but cannot write or see core.dashaun.cloud
        mvc.perform(get("/api/v1/factory/projects")
                        .header("X-Factory-Token", "token-readonly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projects", hasSize(1)))
                .andExpect(jsonPath("$.projects[0].domain").value("dashaun.com"))
                .andExpect(jsonPath("$.projects[0].writable").value(false));

        mvc.perform(get("/api/v1/factory/jobs/{jobId}", dashaunJobId)
                        .header("X-Factory-Token", "token-readonly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("dashaun.com"));

        mvc.perform(get("/api/v1/factory/jobs/{jobId}", coreJobId)
                        .header("X-Factory-Token", "token-readonly"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/factory/jobs")
                        .header("X-Factory-Token", "token-readonly")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "req-ro-denied",
                                "domain", "dashaun.com",
                                "baseSha", BASE_SHA,
                                "instruction", "Should be forbidden"))))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/factory/jobs/{jobId}/cancel", dashaunJobId)
                        .header("X-Factory-Token", "token-readonly")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("reason", "no write permission"))))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/factory/jobs")
                        .header("X-Factory-Token", "token-readonly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs", hasSize(1)))
                .andExpect(jsonPath("$.jobs[0].jobId").value(dashaunJobId));

        // Cross-project denial on MCP tools/call
        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-core")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(10, "factory_status", Map.of("jobId", dashaunJobId))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(-32003));

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-core")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(11, "factory_history", Map.of("domain", "dashaun.com"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(-32003));

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-core")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(12, "factory_history", Map.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.jobs", hasSize(1)))
                .andExpect(jsonPath("$.result.structuredContent.jobs[0].jobId").value(coreJobId));
    }

    @Test
    void exposesAllSevenOperationsOverHttpAndMcpWithRedactedDiffAndNoOpRepeat() throws Exception {
        // MCP handshake and tools/list
        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"));

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"))))
                .andExpect(status().isAccepted());

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/list"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[*].name", containsInAnyOrder(
                        "factory_projects",
                        "factory_submit",
                        "factory_status",
                        "factory_diff",
                        "factory_evidence",
                        "factory_cancel",
                        "factory_history")));

        // factory_projects over MCP
        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(3, "factory_projects", Map.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.structuredContent.projects[0].domain").value("dashaun.com"))
                .andExpect(jsonPath("$.result.structuredContent.projects[0].writable").value(true));

        // factory_submit over MCP
        String submitRaw = mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(4, "factory_submit", Map.of(
                                "requestId", "req-mcp-1",
                                "domain", "dashaun.com",
                                "baseSha", BASE_SHA,
                                "instruction", "Swap Posts before Work in hugo.toml",
                                "allowedPaths", List.of("hugo.toml")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.created").value(true))
                .andExpect(jsonPath("$.result.structuredContent.noOp").value(false))
                .andReturn().getResponse().getContentAsString();
        String jobId = json.readTree(submitRaw).path("result").path("structuredContent").path("jobId").asString();

        // Record diff with secret line to verify redaction
        String rawDiff = """
                --- a/hugo.toml
                +++ b/hugo.toml
                -weight = 20
                +weight = 30
                +Authorization: Bearer ghs_secretvalue12345
                """;
        intake.recordDiff(jobId, rawDiff, List.of("hugo.toml"));

        // factory_diff over HTTP and MCP
        String diffHttp = mvc.perform(get("/api/v1/factory/jobs/{jobId}/diff", jobId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emptyDiff").value(false))
                .andExpect(jsonPath("$.modifiedPaths[0]").value("hugo.toml"))
                .andReturn().getResponse().getContentAsString();
        assertThat(diffHttp).contains("[REDACTED]").doesNotContain("ghs_secretvalue12345");

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(5, "factory_diff", Map.of("jobId", jobId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.modifiedPaths[0]").value("hugo.toml"));

        // factory_evidence over HTTP and MCP
        mvc.perform(get("/api/v1/factory/jobs/{jobId}/evidence", jobId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transitions", hasSize(1)));

        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(6, "factory_evidence", Map.of("jobId", jobId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.transitions", hasSize(1)));

        // No-op repeat 1: identical requestId over HTTP
        mvc.perform(post("/api/v1/factory/jobs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "req-mcp-1",
                                "domain", "dashaun.com",
                                "baseSha", BASE_SHA,
                                "instruction", "Swap Posts before Work in hugo.toml"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(jobId))
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.noOp").value(true));

        // No-op repeat 2: new requestId with semantically identical (domain, baseSha, instruction) over MCP
        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(7, "factory_submit", Map.of(
                                "requestId", "req-mcp-repeat-noop",
                                "domain", "DASHAUN.COM.",
                                "baseSha", BASE_SHA,
                                "instruction", "  Swap   Posts before Work in hugo.toml  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.jobId").value(jobId))
                .andExpect(jsonPath("$.result.structuredContent.created").value(false))
                .andExpect(jsonPath("$.result.structuredContent.noOp").value(true));

        assertThat(jdbc.sql("SELECT count(*) FROM factory_jobs").query(Long.class).single()).isEqualTo(1L);

        // factory_cancel over MCP (idempotent)
        mvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(mcpCall(8, "factory_cancel", Map.of("jobId", jobId, "reason", "operator cancelled"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.state").value("CANCELLED"))
                .andExpect(jsonPath("$.result.structuredContent.cancelRequested").value(true));

        // After cancellation, a new requestId with the same instruction creates a fresh job
        String retryRaw = mvc.perform(post("/api/v1/factory/jobs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token-client-a")
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "req-mcp-after-cancel",
                                "domain", "dashaun.com",
                                "baseSha", BASE_SHA,
                                "instruction", "Swap Posts before Work in hugo.toml"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.noOp").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode retryNode = json.readTree(retryRaw);
        assertThat(retryNode.path("jobId").asString()).isNotEqualTo(jobId);
    }

    private String mcpCall(int id, String toolName, Map<String, Object> arguments) {
        return json.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", id,
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", arguments)));
    }
}
