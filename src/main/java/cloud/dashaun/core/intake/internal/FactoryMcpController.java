package cloud.dashaun.core.intake.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cloud.dashaun.core.catalog.ProjectNotAllowedException;
import cloud.dashaun.core.intake.FactoryCaller;
import cloud.dashaun.core.intake.FactoryIntake;
import cloud.dashaun.core.intake.ForbiddenProjectException;
import cloud.dashaun.core.jobs.InvalidJobTransitionException;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.publisher.PublisherPausedException;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
class FactoryMcpController {

    private static final String PROTOCOL_VERSION = "2025-03-26";

    private final CallerAuthenticator authenticator;
    private final FactoryIntake intake;
    private final JsonMapper json;

    FactoryMcpController(CallerAuthenticator authenticator, FactoryIntake intake, JsonMapper json) {
        this.authenticator = authenticator;
        this.intake = intake;
        this.json = json;
    }

    @PostMapping(path = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> handle(@RequestBody String body, HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);

        JsonNode request;
        try {
            request = json.readTree(body);
        } catch (JacksonException ex) {
            return rpcError(HttpStatus.BAD_REQUEST, null, -32700, "Parse error");
        }
        if (request == null || !request.isObject()) {
            return rpcError(HttpStatus.BAD_REQUEST, null, -32600, "Invalid JSON-RPC request");
        }

        boolean hasId = request.has("id");
        Object id = hasId ? extractId(request.get("id")) : null;
        String method = textOrNull(request, "method");
        if (method == null || method.isBlank()) {
            return rpcError(HttpStatus.BAD_REQUEST, id, -32600, "Missing JSON-RPC method");
        }
        if (!hasId) {
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
        }

        return switch (method) {
            case "initialize" -> rpcResult(id, Map.of(
                    "protocolVersion", PROTOCOL_VERSION,
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", "dashaun-cloud-factory", "version", "0.1.0")));
            case "ping" -> rpcResult(id, Map.of());
            case "tools/list" -> rpcResult(id, Map.of("tools", toolDefinitions()));
            case "tools/call" -> callTool(caller, id, request.path("params"));
            default -> rpcError(HttpStatus.OK, id, -32601, "Method not found: " + method);
        };
    }

    private ResponseEntity<Map<String, Object>> callTool(FactoryCaller caller, @Nullable Object id, JsonNode params) {
        String toolName = textOrNull(params, "name");
        if (toolName == null || toolName.isBlank()) {
            return rpcError(HttpStatus.OK, id, -32602, "Missing tool name");
        }
        JsonNode args = params.path("arguments");
        try {
            Object payload = switch (toolName) {
                case "factory_projects" -> Map.of("projects", intake.projects(caller));
                case "factory_submit" -> intake.submit(caller, new FactoryIntake.SubmitRequest(
                        requireString(args, "requestId"),
                        requireString(args, "domain"),
                        requireString(args, "baseSha"),
                        requireString(args, "instruction"),
                        stringListOrNull(args, "allowedPaths"),
                        textOrNull(args, "runtimeSpace"),
                        intOrNull(args, "maxAttempts"),
                        intOrNull(args, "timeoutSeconds")));
                case "factory_status" -> intake.status(caller, requireString(args, "jobId"));
                case "factory_diff" -> intake.diff(caller, requireString(args, "jobId"));
                case "factory_evidence" -> intake.evidence(caller, requireString(args, "jobId"));
                case "factory_cancel" -> intake.cancel(
                        caller,
                        requireString(args, "jobId"),
                        requireString(args, "reason"));
                case "factory_history" -> Map.of("jobs", intake.history(
                        caller,
                        textOrNull(args, "domain"),
                        intOrDefault(args, "limit", 20)));
                default -> null;
            };
            if (payload == null) {
                return rpcError(HttpStatus.OK, id, -32602, "Unknown tool: " + toolName);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("content", List.of(Map.of("type", "text", "text", json.writeValueAsString(payload))));
            result.put("structuredContent", payload);
            result.put("isError", false);
            return rpcResult(id, result);
        } catch (ForbiddenProjectException ex) {
            return rpcError(HttpStatus.FORBIDDEN, id, -32003, ex.getMessage());
        } catch (JobNotFoundException | InvalidJobTransitionException | ProjectNotAllowedException
                | PublisherPausedException | IllegalArgumentException ex) {
            Map<String, Object> toolError = new LinkedHashMap<>();
            toolError.put("content", List.of(Map.of("type", "text", "text", ex.getMessage())));
            toolError.put("isError", true);
            return rpcResult(id, toolError);
        }
    }

    private ResponseEntity<Map<String, Object>> rpcResult(@Nullable Object id, Object result) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", id);
        envelope.put("result", result);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(envelope);
    }

    private ResponseEntity<Map<String, Object>> rpcError(
            HttpStatus status, @Nullable Object id, int code, String message) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", id);
        envelope.put("error", Map.of("code", code, "message", message));
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(envelope);
    }

    private static List<Map<String, Object>> toolDefinitions() {
        return List.of(
                tool("factory_projects", "List allowlisted factory projects authorized for the caller",
                        Map.of("type", "object", "properties", Map.of())),
                tool("factory_submit", "Submit a durable factory change job and return its job ID",
                        Map.of(
                                "type", "object",
                                "required", List.of("requestId", "domain", "baseSha", "instruction"),
                                "properties", Map.of(
                                        "requestId", Map.of("type", "string"),
                                        "domain", Map.of("type", "string"),
                                        "baseSha", Map.of("type", "string"),
                                        "instruction", Map.of("type", "string"),
                                        "allowedPaths", Map.of("type", "array", "items", Map.of("type", "string")),
                                        "runtimeSpace", Map.of("type", "string"),
                                        "maxAttempts", Map.of("type", "integer"),
                                        "timeoutSeconds", Map.of("type", "integer")))),
                tool("factory_status", "Fetch durable status, publication, and delivery state for a job",
                        Map.of(
                                "type", "object",
                                "required", List.of("jobId"),
                                "properties", Map.of("jobId", Map.of("type", "string")))),
                tool("factory_diff", "Fetch sanitized unified diff and modified paths for a job",
                        Map.of(
                                "type", "object",
                                "required", List.of("jobId"),
                                "properties", Map.of("jobId", Map.of("type", "string")))),
                tool("factory_evidence", "Fetch transitions, PR checks, publication, and delivery evidence for a job",
                        Map.of(
                                "type", "object",
                                "required", List.of("jobId"),
                                "properties", Map.of("jobId", Map.of("type", "string")))),
                tool("factory_cancel", "Request idempotent cancellation of a queued or in-flight job",
                        Map.of(
                                "type", "object",
                                "required", List.of("jobId", "reason"),
                                "properties", Map.of(
                                        "jobId", Map.of("type", "string"),
                                        "reason", Map.of("type", "string")))),
                tool("factory_history", "List recent factory jobs authorized for the caller",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "domain", Map.of("type", "string"),
                                        "limit", Map.of("type", "integer")))));
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> inputSchema) {
        return Map.of("name", name, "description", description, "inputSchema", inputSchema);
    }

    private static @Nullable Object extractId(@Nullable JsonNode idNode) {
        if (idNode == null || idNode.isNull()) {
            return null;
        }
        if (idNode.isIntegralNumber()) {
            return idNode.asLong();
        }
        return idNode.asString();
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    private static String requireString(JsonNode node, String field) {
        String value = textOrNull(node, field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static @Nullable Integer intOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.path(field);
        return value.isIntegralNumber() ? value.asInt() : null;
    }

    private static int intOrDefault(JsonNode node, String field, int defaultValue) {
        Integer value = intOrNull(node, field);
        return value != null ? value : defaultValue;
    }

    private static @Nullable List<String> stringListOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.path(field);
        if (!value.isArray()) {
            return null;
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : value) {
            if (item.isString() && !item.stringValue().isBlank()) {
                list.add(item.stringValue().trim());
            }
        }
        return List.copyOf(list);
    }
}
