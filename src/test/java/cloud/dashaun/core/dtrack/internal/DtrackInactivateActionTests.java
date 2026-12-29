package cloud.dashaun.core.dtrack.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.chronicle.EventDetails;
import cloud.dashaun.core.chronicle.EventIngestion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Verifies live INACTIVATE behavior (dry-run=false), including the interaction between inactivating a
 * superseded version and clearing its isLatest flag in the same sweep.
 */
@SpringBootTest(properties = { "dtrack.reconcile.enabled=true", "dtrack.reconcile.dry-run=false",
        "dtrack.reconcile.action=INACTIVATE", "dtrack.api-key=test-key", "dtrack.reconcile.on-startup=false" })
@Import({ PostgresTestConfiguration.class, DtrackInactivateActionTests.FakeClientConfiguration.class })
class DtrackInactivateActionTests {

    private static final String REPO = "dashaun-cloud/dashaun-cloud-core";
    private static final Instant BASE = Instant.parse("2026-12-20T00:00:00Z");

    @Autowired Reconciler reconciler;
    @Autowired StatefulFakeDtrackClient fake;
    @Autowired EventIngestion ingestion;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void reset() {
        awaitPublicationsCompleted();
        jdbc.sql("DELETE FROM dtrack_reconcile_audit").update();
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
        fake.reset();
    }

    @Test
    void clearLatestDoesNotReactivateVersionInactivatedInSameSweep() {
        seedRelease("0.1.10", BASE);
        seedRelease("0.1.11", BASE.plusSeconds(60));
        seedDeployed("0.1.11", BASE.plusSeconds(120), "tetsube");
        fake.seed("dashaun-cloud-core",
                version("uuid-10", "0.1.10", true, true),
                version("uuid-11", "0.1.11", true, false));

        reconciler.reconcile(REPO, "deployed-launch");

        assertThat(fake.clearedLatestCalls).singleElement().satisfies(v -> {
            assertThat(v.version()).isEqualTo("0.1.10");
            assertThat(v.active()).isFalse();
        });
        assertThat(fake.stored("dashaun-cloud-core", "0.1.10")).satisfies(v -> {
            assertThat(v.active()).isFalse();
            assertThat(v.latest()).isFalse();
        });
        assertThat(fake.stored("dashaun-cloud-core", "0.1.11")).satisfies(v -> {
            assertThat(v.active()).isTrue();
            assertThat(v.latest()).isTrue();
        });

        // A follow-up scheduled sweep must find nothing left to inactivate or update
        int auditRowsAfterDeploy = auditCount();
        fake.clearCallLog();

        reconciler.reconcile(REPO, "schedule");

        assertThat(fake.inactivatedCalls).isEmpty();
        assertThat(fake.clearedLatestCalls).isEmpty();
        assertThat(fake.setLatestCalls).isEmpty();
        assertThat(auditCount()).isEqualTo(auditRowsAfterDeploy);
    }

    private int auditCount() {
        return jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Integer.class).single();
    }

    private void awaitPublicationsCompleted() {
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc
                .sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL")
                .query(Long.class)
                .single() == 0);
    }

    private void seedRelease(String version, Instant when) {
        ingestion.ingest(new ChronicleEvent(UUID.randomUUID().toString(), when, "dashaun.cloud", REPO,
                Category.RELEASE, "Released " + version, Visibility.PUBLIC, "manual",
                new EventDetails.ReleaseDetails(version, "v" + version, false, null, null)));
        awaitPublicationsCompleted();
    }

    private void seedDeployed(String version, Instant when, String foundation) {
        ingestion.ingest(new ChronicleEvent(UUID.randomUUID().toString(), when, "dashaun.cloud", REPO,
                Category.LAUNCH, "Deployed dashaun-cloud-core " + version + " to " + foundation, Visibility.PUBLIC,
                "manual",
                new EventDetails.LaunchDetails("DEPLOYED", version, foundation, "4.2.0", "25", null)));
        awaitPublicationsCompleted();
    }

    private static DtrackClient.ProjectVersion version(String uuid, String version, boolean active, boolean latest) {
        return new DtrackClient.ProjectVersion(uuid, "dashaun-cloud-core", version, active, latest);
    }

    /**
     * Stateful fake matching Dependency-Track's POST /api/v1/project semantics, where each update replaces
     * both {@code active} and {@code isLatest} with the values sent by {@link RestDtrackClient}.
     */
    static class StatefulFakeDtrackClient implements DtrackClient {

        final Map<String, List<ProjectVersion>> store = new HashMap<>();
        final List<ProjectVersion> inactivatedCalls = new ArrayList<>();
        final List<ProjectVersion> setLatestCalls = new ArrayList<>();
        final List<ProjectVersion> clearedLatestCalls = new ArrayList<>();

        void seed(String name, ProjectVersion... versions) {
            store.put(name, new ArrayList<>(List.of(versions)));
        }

        ProjectVersion stored(String name, String version) {
            return store.getOrDefault(name, List.of()).stream()
                    .filter(v -> v.version().equals(version))
                    .findFirst()
                    .orElseThrow();
        }

        void clearCallLog() {
            inactivatedCalls.clear();
            setLatestCalls.clear();
            clearedLatestCalls.clear();
        }

        void reset() {
            store.clear();
            clearCallLog();
        }

        @Override
        public List<ProjectVersion> versions(String name) {
            return List.copyOf(store.getOrDefault(name, List.of()));
        }

        @Override
        public void setInactive(ProjectVersion version) {
            inactivatedCalls.add(version);
            replace(new ProjectVersion(version.uuid(), version.name(), version.version(), false, version.latest()));
        }

        @Override
        public void setLatest(ProjectVersion version) {
            setLatestCalls.add(version);
            replace(new ProjectVersion(version.uuid(), version.name(), version.version(), true, true));
        }

        @Override
        public void clearLatest(ProjectVersion version) {
            clearedLatestCalls.add(version);
            replace(new ProjectVersion(version.uuid(), version.name(), version.version(), version.active(), false));
        }

        @Override
        public void delete(ProjectVersion version) {
            store.getOrDefault(version.name(), List.of()).removeIf(v -> v.uuid().equals(version.uuid()));
        }

        private void replace(ProjectVersion updated) {
            List<ProjectVersion> list = store.get(updated.name());
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).uuid().equals(updated.uuid())) {
                    list.set(i, updated);
                    return;
                }
            }
            throw new IllegalStateException("Unknown project version: " + updated.uuid());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeClientConfiguration {

        @Bean
        @Primary
        DtrackClient fakeDtrackClient() {
            return new StatefulFakeDtrackClient();
        }
    }
}
