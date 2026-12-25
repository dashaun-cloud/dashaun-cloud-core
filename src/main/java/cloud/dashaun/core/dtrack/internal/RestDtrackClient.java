package cloud.dashaun.core.dtrack.internal;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dependency-Track v1 client. Versions of a project are sibling project rows, so listing the name returns
 * every release version. Inactivation and deletion go through the project endpoints and require
 * portfolio-management permissions on the API key.
 */
class RestDtrackClient implements DtrackClient {

    private static final Logger log = LoggerFactory.getLogger(RestDtrackClient.class);

    private final RestClient rest;
    private final JsonMapper json;

    RestDtrackClient(String baseUrl, String apiKey, JsonMapper json) {
        String base = baseUrl.endsWith("/api/v1") ? baseUrl : baseUrl.replaceAll("/$", "") + "/api/v1";
        // Bound every call so a hung Dependency-Track connection can never stall the sweep threads
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofSeconds(30));
        this.rest = RestClient.builder()
                .baseUrl(base)
                .requestFactory(requestFactory)
                .defaultHeader("X-Api-Key", apiKey)
                .build();
        this.json = json;
    }

    @Override
    public List<ProjectVersion> versions(String name) {
        String body = rest.get().uri(uri -> uri.path("/project").queryParam("name", name).queryParam("limit", 100).build())
                .retrieve().body(String.class);
        if (body == null || body.isBlank()) {
            return List.of();
        }
        List<ProjectVersion> versions = new ArrayList<>();
        for (JsonNode project : json.readTree(body)) {
            versions.add(new ProjectVersion(text(project, "uuid"), text(project, "name"), text(project, "version"),
                    project.path("active").asBoolean(true), project.path("isLatest").asBoolean(false)));
        }
        return versions;
    }

    @Override
    public void setInactive(ProjectVersion version) {
        // The project update endpoint replaces the fields it receives, so always
        // send the full flag state: leaving isLatest out would reset it.
        String payload = json.writeValueAsString(Map.of("uuid", version.uuid(), "name", version.name(),
                "version", version.version(), "active", false, "isLatest", version.latest()));
        rest.post().uri("/project").contentType(MediaType.APPLICATION_JSON).body(payload)
                .retrieve().toBodilessEntity();
        log.info("Inactivated in Dependency-Track: {} {}", version.name(), version.version());
    }

    @Override
    public void setLatest(ProjectVersion version) {
        String payload = json.writeValueAsString(Map.of("uuid", version.uuid(), "name", version.name(),
                "version", version.version(), "active", true, "isLatest", true));
        rest.post().uri("/project").contentType(MediaType.APPLICATION_JSON).body(payload)
                .retrieve().toBodilessEntity();
        log.info("Marked as latest in Dependency-Track: {} {}", version.name(), version.version());
    }

    @Override
    public void clearLatest(ProjectVersion version) {
        String payload = json.writeValueAsString(Map.of("uuid", version.uuid(), "name", version.name(),
                "version", version.version(), "active", version.active(), "isLatest", false));
        rest.post().uri("/project").contentType(MediaType.APPLICATION_JSON).body(payload)
                .retrieve().toBodilessEntity();
        log.info("Cleared latest flag in Dependency-Track: {} {}", version.name(), version.version());
    }

    @Override
    public void delete(ProjectVersion version) {
        rest.delete().uri("/project/{uuid}", version.uuid()).retrieve().toBodilessEntity();
        log.info("Deleted from Dependency-Track: {} {}", version.name(), version.version());
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString();
    }
}
