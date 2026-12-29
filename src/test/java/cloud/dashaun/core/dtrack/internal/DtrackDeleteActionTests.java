package cloud.dashaun.core.dtrack.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The dry-run=false and DELETE variants boot their own context: the reconciler must actually call the
 * client and record {@code dry_run=false} audit rows.
 */
@SpringBootTest(properties = { "dtrack.reconcile.enabled=true", "dtrack.reconcile.dry-run=false",
        "dtrack.reconcile.action=DELETE", "dtrack.api-key=test-key", "dtrack.reconcile.on-startup=false" })
@Import({ PostgresTestConfiguration.class, DtrackDeleteActionTests.FakeClientConfiguration.class })
class DtrackDeleteActionTests {

    private static final String REPO = "dashaun-cloud/dashaun-cloud-core";
    private static final Instant BASE = Instant.parse("2026-12-20T00:00:00Z");

    @Autowired Reconciler reconciler;
    @Autowired FakeDtrackClient fake;
    @Autowired EventIngestion ingestion;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void resetDatabase() {
        awaitPublicationsCompleted();
        jdbc.sql("DELETE FROM dtrack_reconcile_audit").update();
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
        fake.inactivated.clear();
        fake.deleted.clear();
        fake.latestSet.clear();
        fake.latestCleared.clear();
        fake.versions.clear();
    }

    @Test
    void deleteActionDeletesStaleVersionAndRecordsDryRunFalse() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        // both versions already carry the right latest flag, so the sweep records no LATEST row
        fake.versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", false, false), version("uuid-5", "0.1.5", true, true)));

        reconciler.reconcile(REPO, "test");

        assertThat(fake.deleted).containsExactly("uuid-0");
        assertThat(fake.inactivated).isEmpty();
        var rows = jdbc.sql("SELECT action, dry_run FROM dtrack_reconcile_audit")
                .query((row, index) -> row.getString("action") + "|" + row.getBoolean("dry_run"))
                .list();
        assertThat(rows).containsExactly("DELETE|false");
    }

    @Test
    void deleteActionSkipsClearLatestOnDeletedVersion() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        fake.versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true, true), version("uuid-5", "0.1.5", true, false)));

        reconciler.reconcile(REPO, "test");

        assertThat(fake.deleted).containsExactly("uuid-0");
        assertThat(fake.latestCleared).isEmpty();
        assertThat(fake.latestSet).containsExactly("uuid-5");
        var rows = jdbc.sql("SELECT project_version, action, dry_run FROM dtrack_reconcile_audit ORDER BY id")
                .query((row, index) -> row.getString("project_version") + "|" + row.getString("action") + "|"
                        + row.getBoolean("dry_run"))
                .list();
        assertThat(rows).containsExactly("0.1.0|DELETE|false", "0.1.5|LATEST|false");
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

    private static DtrackClient.ProjectVersion version(String uuid, String version, boolean active) {
        return version(uuid, version, active, false);
    }

    private static DtrackClient.ProjectVersion version(String uuid, String version, boolean active, boolean latest) {
        return new DtrackClient.ProjectVersion(uuid, "dashaun-cloud-core", version, active, latest);
    }

    static class FakeDtrackClient implements DtrackClient {

        final java.util.Set<String> inactivated = new java.util.HashSet<>();
        final java.util.Set<String> deleted = new java.util.HashSet<>();
        final java.util.Set<String> latestSet = new java.util.HashSet<>();
        final java.util.Set<String> latestCleared = new java.util.HashSet<>();
        final java.util.Map<String, List<ProjectVersion>> versions = new java.util.HashMap<>();

        @Override
        public List<ProjectVersion> versions(String name) {
            return versions.getOrDefault(name, List.of());
        }

        @Override
        public void setInactive(ProjectVersion version) {
            inactivated.add(version.uuid());
        }

        @Override
        public void setLatest(ProjectVersion version) {
            latestSet.add(version.uuid());
        }

        @Override
        public void clearLatest(ProjectVersion version) {
            latestCleared.add(version.uuid());
        }

        @Override
        public void delete(ProjectVersion version) {
            deleted.add(version.uuid());
        }
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class FakeClientConfiguration {

        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        DtrackClient fakeDtrackClient() {
            return new FakeDtrackClient();
        }
    }
}
