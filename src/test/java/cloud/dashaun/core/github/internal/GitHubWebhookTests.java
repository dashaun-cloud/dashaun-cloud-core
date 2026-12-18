package cloud.dashaun.core.github.internal;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import cloud.dashaun.core.PostgresTestConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "chronicle.api-key=integration-test-key",
        "chronicle.github.webhook-secret=" + GitHubWebhookTests.SECRET,
        "chronicle.github.default-domain=dashaun.cloud",
        "chronicle.github.domains[dashaun-group]=dashaun.group",
        "chronicle.github.domains[dashaun-group/docs]=docs.dashaun.group"
})
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
class GitHubWebhookTests {

    static final String SECRET = "webhook-test-secret";
    private static final String WEBHOOK = "/api/v1/webhooks/github";
    private static final String EVENTS = "/api/v1/events";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void resetDatabase() {
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc
                .sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL").query(Long.class).single() == 0);
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
    }

    @Test
    void rejectsUnsignedAndWronglySignedDeliveries() throws Exception {
        String body = release("published", "v1.0.0", false, 1);
        mvc.perform(post(WEBHOOK).header("X-GitHub-Event", "release").contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(WEBHOOK).header("X-GitHub-Event", "release").header("X-Hub-Signature-256", "sha256=00")
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(WEBHOOK).header("X-GitHub-Event", "release")
                .header("X-Hub-Signature-256", sign(body.replace("1.0.0", "6.6.6")))
                .contentType(APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.events.length()").value(0));
    }

    @Test
    void ignoresPingsAndActionsWithNothingToRecord() throws Exception {
        deliver("ping", """
                {"zen":"Keep it logically awesome.","hook_id":1}
                """).andExpect(status().isNoContent());
        deliver("release", release("created", "v1.0.0", false, 1)).andExpect(status().isNoContent());
        deliver("push", "{}").andExpect(status().isNoContent());
        deliver("release", "{not json").andExpect(status().isBadRequest());
    }

    @Test
    void recordsPublishedReleasesOnceWithTheirSbom() throws Exception {
        String body = release("published", "v1.2.0", false, 42);
        deliver("release", body).andExpect(status().isCreated());
        deliver("release", body).andExpect(status().isOk());

        mvc.perform(get(EVENTS).param("category", "RELEASE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].domain").value("dashaun.group"))
                .andExpect(jsonPath("$.events[0].repo").value("dashaun-group/site"))
                .andExpect(jsonPath("$.events[0].visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.events[0].source").value("github-webhook"))
                .andExpect(jsonPath("$.events[0].timestamp").value("2026-12-18T18:00:00Z"))
                .andExpect(jsonPath("$.events[0].summary").value("Released dashaun-group/site 1.2.0"))
                .andExpect(jsonPath("$.events[0].details.version").value("1.2.0"))
                .andExpect(jsonPath("$.events[0].details.tag").value("v1.2.0"))
                .andExpect(jsonPath("$.events[0].details.prerelease").value(false))
                .andExpect(jsonPath("$.events[0].details.sbomUrl")
                        .value("https://github.com/dashaun-group/site/releases/download/v1.2.0/site-1.2.0.cdx.json"));
    }

    @Test
    void mapsDomainsByRepositoryThenOwnerThenDefault() throws Exception {
        deliver("release", release("published", "v1.0.0", false, 1).replace("dashaun-group/site", "dashaun-group/docs"))
                .andExpect(status().isCreated());
        deliver("release", release("published", "v1.0.0", false, 2).replace("dashaun-group/site", "someone/else"))
                .andExpect(status().isCreated());
        mvc.perform(get(EVENTS).param("domain", "docs.dashaun.group")).andExpect(jsonPath("$.events.length()").value(1));
        mvc.perform(get(EVENTS).param("domain", "dashaun.cloud")).andExpect(jsonPath("$.events.length()").value(1));
    }

    @Test
    void keepsPrivateRepositoriesBehindGitHubAuth() throws Exception {
        deliver("release", release("published", "v2.0.0-RC1", true, 7)).andExpect(status().isCreated());
        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.events.length()").value(0));
        mvc.perform(get(EVENTS).principal(() -> "github-user"))
                .andExpect(jsonPath("$.events[0].visibility").value("GITHUB_AUTH"))
                .andExpect(jsonPath("$.events[0].details.prerelease").value(true));
    }

    @Test
    void tracksDependabotAlertsAndKeepsOpenFindingsPrivate() throws Exception {
        deliver("dependabot_alert", alert("created", "2026-12-18T12:00:00Z", null)).andExpect(status().isCreated());
        deliver("dependabot_alert", alert("dismissed", "2026-12-18T12:30:00Z", "tolerable_risk"))
                .andExpect(status().isNoContent());

        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.events.length()").value(0));
        mvc.perform(get("/api/v1/metrics/security").principal(() -> "github-user"))
                .andExpect(jsonPath("$.detected").value(1));

        deliver("dependabot_alert", alert("fixed", "2026-12-18T13:00:00Z", null)).andExpect(status().isCreated());

        mvc.perform(get(EVENTS).param("category", "SECURITY"))
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].details.status").value("PATCHED"))
                .andExpect(jsonPath("$.events[0].details.cveId").value("CVE-2026-22222"))
                .andExpect(jsonPath("$.events[0].details.severity").value("HIGH"))
                .andExpect(jsonPath("$.events[0].details.affectedArtifact")
                        .value("org.example:vulnerable-lib"))
                .andExpect(jsonPath("$.events[0].details.resolvedAt").value("2026-12-18T13:00:00Z"));
        mvc.perform(get("/api/v1/metrics/security"))
                .andExpect(jsonPath("$.patched").value(1))
                .andExpect(jsonPath("$.averagePublishToPatchSeconds").value(3600.0));
        mvc.perform(get("/api/v1/metrics/security").principal(() -> "github-user"))
                .andExpect(jsonPath("$.detected").value(0)).andExpect(jsonPath("$.patched").value(1));
    }

    @Test
    void recordsMergedDependabotBumpsAsUpgrades() throws Exception {
        deliver("pull_request", pullRequest("dependabot[bot]", true,
                "Bump org.springframework.boot:spring-boot-starter-parent from 4.1.3 to 4.2.0-RC1"))
                .andExpect(status().isCreated());
        deliver("pull_request", pullRequest("dependabot[bot]", false, "Bump a from 1 to 2"))
                .andExpect(status().isNoContent());
        deliver("pull_request", pullRequest("someone", true, "Bump a from 1 to 2")).andExpect(status().isNoContent());
        deliver("pull_request", pullRequest("dependabot[bot]", true, "Bump the maven group with 3 updates"))
                .andExpect(status().isNoContent());

        mvc.perform(get(EVENTS).param("category", "UPGRADE"))
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].details.component").value("spring-boot"))
                .andExpect(jsonPath("$.events[0].details.fromVersion").value("4.1.3"))
                .andExpect(jsonPath("$.events[0].details.toVersion").value("4.2.0-RC1"))
                .andExpect(jsonPath("$.events[0].details.track").value("RC"))
                .andExpect(jsonPath("$.events[0].details.prUrl").value("https://github.com/dashaun-group/site/pull/9"));
    }

    @Test
    void classifiesReleaseTracks() {
        assertThat(GitHubEventMapper.track("4.2.0")).hasToString("GA");
        assertThat(GitHubEventMapper.track("4.2.0-M2")).hasToString("MILESTONE");
        assertThat(GitHubEventMapper.track("4.2.0-RC1")).hasToString("RC");
        assertThat(GitHubEventMapper.track("26-ea+12")).hasToString("EA");
        assertThat(GitHubEventMapper.track("2.0.0-RELEASE")).hasToString("GA");
    }

    private ResultActions deliver(String eventType, String body) throws Exception {
        return mvc.perform(post(WEBHOOK).header("X-GitHub-Event", eventType)
                .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                .header("X-Hub-Signature-256", sign(body)).contentType(APPLICATION_JSON).content(body));
    }

    private static String sign(String body) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static String repository(boolean isPrivate) {
        return """
                {"id":1001,"full_name":"dashaun-group/site","private":%s,"owner":{"login":"dashaun-group"}}
                """.formatted(isPrivate);
    }

    private static String release(String action, String tag, boolean isPrivate, long id) {
        String version = tag.substring(1);
        return """
                {"action":"%s","release":{"id":%d,"tag_name":"%s","name":"site %s","draft":false,
                 "prerelease":%s,"published_at":"2026-12-18T18:00:00Z",
                 "html_url":"https://github.com/dashaun-group/site/releases/tag/%s",
                 "assets":[
                   {"name":"site-%s.jar","browser_download_url":"https://github.com/dashaun-group/site/releases/download/%s/site-%s.jar"},
                   {"name":"site-%s.cdx.json","browser_download_url":"https://github.com/dashaun-group/site/releases/download/%s/site-%s.cdx.json"}]},
                 "repository":%s}
                """.formatted(action, id, tag, version, version.contains("-"), tag, version, tag, version, version,
                tag, version, repository(isPrivate));
    }

    private static String alert(String action, String updatedAt, String dismissedReason) {
        return """
                {"action":"%s","alert":{"number":3,"state":"open",
                 "dependency":{"package":{"ecosystem":"maven","name":"org.example:vulnerable-lib"},"scope":"runtime"},
                 "security_advisory":{"ghsa_id":"GHSA-aaaa-bbbb-cccc","cve_id":"CVE-2026-22222","severity":"high",
                   "published_at":"2026-12-18T12:00:00Z"},
                 "security_vulnerability":{"severity":"high","vulnerable_version_range":"< 1.2.3"},
                 "created_at":"2026-12-18T12:00:00Z","updated_at":"%s","fixed_at":%s,"dismissed_reason":%s},
                 "repository":%s}
                """.formatted(action, updatedAt, action.equals("fixed") ? "\"" + updatedAt + "\"" : "null",
                dismissedReason == null ? "null" : "\"" + dismissedReason + "\"", repository(false));
    }

    private static String pullRequest(String author, boolean merged, String title) {
        return """
                {"action":"closed","number":9,"pull_request":{"id":9009,"number":9,"title":"%s","merged":%s,
                 "merged_at":%s,"html_url":"https://github.com/dashaun-group/site/pull/9","user":{"login":"%s"}},
                 "repository":%s}
                """.formatted(title, merged, merged ? "\"2026-12-18T15:00:00Z\"" : "null", author, repository(false));
    }
}
