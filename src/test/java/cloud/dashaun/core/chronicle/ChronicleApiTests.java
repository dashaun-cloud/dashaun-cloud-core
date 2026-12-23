package cloud.dashaun.core.chronicle;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.chronicle.EventDetails.SecurityStatus;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "chronicle.api-key=integration-test-key")
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ChronicleApiTests {

    private static final String EVENTS = "/api/v1/events";
    private static final String METRICS = "/api/v1/metrics/security";
    private static final Instant WHEN = Instant.parse("2026-12-18T12:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void resetDatabase() {
        await().atMost(Duration.ofSeconds(10)).until(() -> publicationCount(false) == 0);
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
    }

    @Test
    void duplicatePreservesTheOriginalAndPublishesOnce(CapturedOutput output) throws Exception {
        var original = launch(1, WHEN, "dashaun.group", Visibility.PUBLIC);
        var duplicate = launch(1, WHEN.plusSeconds(1), "dashaun.dev", Visibility.GITHUB_AUTH);

        ingest(original).andExpect(status().isCreated());
        ingest(duplicate).andExpect(status().isOk());

        mvc.perform(get(EVENTS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].timestamp").value(WHEN.toString()))
                .andExpect(jsonPath("$.events[0].domain").value("dashaun.group"))
                .andExpect(jsonPath("$.events[0].category").value("LAUNCH"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(publicationCount(true)).isEqualTo(1);
            assertThat(output.getAll()).containsOnlyOnce("Security module received Chronicle event " + original.id());
        });
    }

    @Test
    void rejectsMissingAndWrongKeysBeforeReadingTheBody() throws Exception {
        mvc.perform(post(EVENTS).contentType(APPLICATION_JSON).content("invalid")).andExpect(status().isUnauthorized());
        mvc.perform(post(EVENTS).header("X-Chronicle-Key", "wrong").contentType(APPLICATION_JSON)
                .content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(post(EVENTS).header("X-Chronicle-Key", "integration-test-key").contentType(APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void filtersBothTimelinesAndUsesTheAuthenticatedPrincipalForVisibility() throws Exception {
        ingest(launch(1, WHEN, "dashaun.group", Visibility.PUBLIC)).andExpect(status().isCreated());
        ingest(launch(2, WHEN.plusSeconds(1), "dashaun.group", Visibility.GITHUB_AUTH)).andExpect(status().isCreated());
        ingest(launch(3, WHEN.plusSeconds(2), "dashaun.cc", Visibility.PUBLIC)).andExpect(status().isCreated());

        mvc.perform(get(EVENTS)).andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].domain").value("dashaun.cc"));
        mvc.perform(get(EVENTS).param("domain", "dashaun.group").header("X-Chronicle-Key", "integration-test-key"))
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].id").value(id(1)));
        var groupTimeline = EVENTS.replace("/events", "/domains/dashaun.group/events");
        mvc.perform(get(groupTimeline)).andExpect(jsonPath("$.events.length()").value(1));
        mvc.perform(get(groupTimeline).principal(() -> "github-user")).andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].id").value(id(2)));
    }

    @Test
    void paginatesTiedTimestampsAndAppliesCategoryAndTimeFilters() throws Exception {
        ingest(launch(1, WHEN, "dashaun.group", Visibility.PUBLIC)).andExpect(status().isCreated());
        ingest(launch(2, WHEN, "dashaun.group", Visibility.PUBLIC)).andExpect(status().isCreated());
        ingest(launch(3, WHEN.plusSeconds(1), "dashaun.group", Visibility.PUBLIC)).andExpect(status().isCreated());
        ingest(security(4, "CVE-2026-1001", SecurityStatus.AVOIDED, null, Visibility.PUBLIC))
                .andExpect(status().isCreated());

        var first = mvc.perform(get(EVENTS).param("category", "LAUNCH").param("since", WHEN.toString())
                        .param("until", WHEN.plusSeconds(1).toString()).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.events[0].id").value(id(2)))
                .andReturn().getResponse().getContentAsString();
        String cursor = json.readTree(first).path("nextCursor").asString();

        mvc.perform(get(EVENTS).param("category", "LAUNCH").param("since", WHEN.toString())
                        .param("until", WHEN.plusSeconds(1).toString()).param("limit", "1").param("cursor", cursor))
                .andExpect(jsonPath("$.events.length()").value(1)).andExpect(jsonPath("$.events[0].id").value(id(1)))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
        mvc.perform(get(EVENTS).param("cursor", "invalid")).andExpect(status().isBadRequest());
        mvc.perform(get(EVENTS).param("limit", "201")).andExpect(status().isBadRequest());
    }

    @Test
    void rollsUpVisibleHistoryAndUsesTheLatestStatusForOpenFindings() throws Exception {
        submitFinding(1, "CVE-2026-1001", SecurityStatus.DETECTED, null, Visibility.PUBLIC);
        submitFinding(2, "CVE-2026-1001", SecurityStatus.PR_OPENED, null, Visibility.PUBLIC);
        submitFinding(3, "CVE-2026-1001", SecurityStatus.PATCHED, 60L, Visibility.PUBLIC);
        submitFinding(4, "CVE-2026-1002", SecurityStatus.AVOIDED, null, Visibility.PUBLIC);
        submitFinding(5, "CVE-2026-1003", SecurityStatus.DETECTED, null, Visibility.PUBLIC);
        submitFinding(6, "CVE-2026-1004", SecurityStatus.DETECTED, null, Visibility.PUBLIC);
        submitFinding(7, "CVE-2026-1004", SecurityStatus.PR_OPENED, null, Visibility.PUBLIC);
        submitFinding(8, "CVE-2026-1003", SecurityStatus.PATCHED, 120L, Visibility.GITHUB_AUTH);
        submitFinding(9, "CVE-2026-1005", SecurityStatus.PATCHED, null, Visibility.PUBLIC);

        mvc.perform(get(METRICS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.avoided").value(1)).andExpect(jsonPath("$.patched").value(2))
                .andExpect(jsonPath("$.detected").value(1)).andExpect(jsonPath("$.prOpened").value(1))
                .andExpect(jsonPath("$.averagePublishToPatchSeconds").value(60.0));

        mvc.perform(get(METRICS).principal(() -> "github-user"))
                .andExpect(jsonPath("$.patched").value(3)).andExpect(jsonPath("$.detected").value(0))
                .andExpect(jsonPath("$.averagePublishToPatchSeconds").value(90.0));
    }

    @Test
    void servesTheCycloneDxSbomThroughActuator() throws Exception {
        mvc.perform(get("/actuator/sbom")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ids").value(hasItem("application")));

        mvc.perform(get("/actuator/sbom/application")).andExpect(status().isOk())
                .andExpect(jsonPath("$.bomFormat").value("CycloneDX"))
                .andExpect(jsonPath("$.components").isNotEmpty());
    }

    private ResultActions ingest(ChronicleEvent event) throws Exception {
        return mvc.perform(post(EVENTS).header("X-Chronicle-Key", "integration-test-key")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(event)));
    }

    private long publicationCount(boolean completed) {
        return jdbc.sql("SELECT count(*) FROM event_publication WHERE (completion_date IS NOT NULL) = :completed")
                .param("completed", completed).query(Long.class).single();
    }

    private void submitFinding(int number, String cve, SecurityStatus status, @Nullable Long resolvedSeconds,
            Visibility visibility) throws Exception {
        ingest(security(number, cve, status, resolvedSeconds, visibility)).andExpect(status().isCreated());
    }

    private static ChronicleEvent security(int number, String cve, SecurityStatus status, @Nullable Long resolvedSeconds,
            Visibility visibility) {
        var details = new EventDetails.SecurityDetails(cve, "HIGH", status, WHEN,
                resolvedSeconds == null ? null : WHEN.plusSeconds(resolvedSeconds), "dependency", "1.0", "sbom:1");
        return new ChronicleEvent(id(number), WHEN.plusSeconds(number), "dashaun.group", "dashaun-group/site",
                Category.SECURITY, "Security update", visibility, "manual", details);
    }

    private static ChronicleEvent launch(int number, Instant when, String domain, Visibility visibility) {
        return new ChronicleEvent(id(number), when, domain, domain + "/site", Category.LAUNCH, "Launch", visibility,
                "manual", new EventDetails.LaunchDetails("launch", "0.1.5", "lab", "4.2.0", "25", null));
    }

    private static String id(int number) {
        return new UUID(0, number).toString();
    }
}
