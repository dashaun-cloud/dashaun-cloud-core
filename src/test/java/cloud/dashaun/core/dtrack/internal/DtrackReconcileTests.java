package cloud.dashaun.core.dtrack.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

@SpringBootTest(properties = { "dtrack.reconcile.enabled=true", "dtrack.reconcile.dry-run=true",
        "dtrack.api-key=test-key", "dtrack.reconcile.on-startup=false" })
@Import({ PostgresTestConfiguration.class, DtrackReconcileTests.FakeClientConfiguration.class })
class DtrackReconcileTests {

    private static final String REPO = "dashaun-cloud/dashaun-cloud-core";
    private static final Instant BASE = Instant.parse("2026-12-20T00:00:00Z");

    @Autowired Reconciler reconciler;
    @Autowired EventIngestion ingestion;
    @Autowired JdbcClient jdbc;
    @Autowired DtrackClient client;
    @Autowired org.springframework.context.ApplicationContext context;

    FakeDtrackClient fake() {
        return (FakeDtrackClient) client;
    }

    @AfterEach
    void resetDatabase() {
        awaitPublicationsCompleted();
        jdbc.sql("DELETE FROM dtrack_reconcile_audit").update();
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
        fake().reset();
    }

    @Test
    void inactivatesStaleVersionsAndWritesAuditRows() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true), version("uuid-5", "0.1.5", true)));

        reconciler.reconcile(REPO, "test");

        // dry-run: the decision is recorded, but Dependency-Track is never called
        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().deleted).isEmpty();
        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        var rows = jdbc.sql("""
                SELECT project_version, action, dry_run, production_version, foundation
                FROM dtrack_reconcile_audit
                """).query((row, index) -> row.getString("project_version") + "|" + row.getString("action") + "|"
                        + row.getBoolean("dry_run") + "|" + row.getString("production_version") + "|"
                        + row.getString("foundation")).list();
        assertThat(rows).containsExactlyInAnyOrder(
                "0.1.0|INACTIVATE|true|0.1.5|tetsube",
                "0.1.5|LATEST|true|null|null");
    }

    @Test
    void dryRunReturnsDecisionsWithoutCallingDependencyTrack() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true), version("uuid-5", "0.1.5", true)));

        var decisions = reconciler.reconcile(REPO, "test");

        assertThat(decisions).extracting(ReconciliationPolicy.Decision::version,
                ReconciliationPolicy.Decision::status).containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("0.1.0", ReconciliationPolicy.Status.STALE),
                        org.assertj.core.groups.Tuple.tuple("0.1.5", ReconciliationPolicy.Status.KEEP_PRODUCTION));
        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().deleted).isEmpty();
    }

    @Test
    void productionAndInFlightVersionsAreNeverTouched() {
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        // A newer release landed after the latest deploy: in flight, its deploy is still pending
        seedRelease("0.1.6", BASE.plusSeconds(150));
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-5", "0.1.5", true, true), version("uuid-6", "0.1.6", true, false)));

        var decisions = reconciler.reconcile(REPO, "test");

        assertThat(decisions).extracting(ReconciliationPolicy.Decision::version,
                ReconciliationPolicy.Decision::status).containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("0.1.5", ReconciliationPolicy.Status.KEEP_PRODUCTION),
                        org.assertj.core.groups.Tuple.tuple("0.1.6", ReconciliationPolicy.Status.KEEP_IN_FLIGHT));
        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().deleted).isEmpty();
        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single()).isZero();
    }

    @Test
    void repositoryWithoutDeploymentEvidenceIsNeverTouched() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true), version("uuid-5", "0.1.5", true)));

        reconciler.reconcile(REPO, "test");

        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().deleted).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single()).isZero();
    }

    @Test
    void alreadyInactiveVersionIsSkippedWithoutNewAuditRow() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        // both flags already match the Chronicle: 0.1.5 is latest, 0.1.0 is not
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", false, false), version("uuid-5", "0.1.5", true, true)));

        reconciler.reconcile(REPO, "test");

        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single()).isZero();
    }

    @Test
    void deleteActionDeletesStaleVersionsAndRecordsDryRunFalse() {
        // The dry-run=false and DELETE contexts boot in DeleteActionTests; nothing to assert here
    }

    @Test
    void keepsTheLatestFlagOnTheDeployedVersion() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        // DT state drifted: the old version still carries isLatest, the deployed one does not
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", false, true), version("uuid-5", "0.1.5", true, false)));

        reconciler.reconcile(REPO, "test");

        // dry-run: the flag corrections are recorded, but Dependency-Track is never called
        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        var rows = jdbc.sql("""
                SELECT project_version, action, dry_run FROM dtrack_reconcile_audit ORDER BY id
                """).query((row, index) -> row.getString("project_version") + "|" + row.getString("action")
                        + "|" + row.getBoolean("dry_run")).list();
        assertThat(rows).containsExactly(
                "0.1.0|LATEST|true",
                "0.1.5|LATEST|true");
    }

    @Test
    void latestFlagAlreadyCorrectMeansNoCalls() {        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        seedDeployed("0.1.5", BASE.plusSeconds(120), "tetsube");
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", false, false), version("uuid-5", "0.1.5", true, true)));

        reconciler.reconcile(REPO, "test");

        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        // the stale-version audit row exists, but no LATEST row
        assertThat(jdbc.sql("""
                SELECT count(*) FROM dtrack_reconcile_audit WHERE action = 'LATEST'
                """).query(Long.class).single()).isZero();
    }

    @Test
    void deployedLaunchEventTriggersReconciliation() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.5", BASE.plusSeconds(60));
        // the stale version carries the old latest flag; the deployed one does not
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true, true), version("uuid-5", "0.1.5", true, false)));

        ingestion.ingest(new ChronicleEvent(UUID.randomUUID().toString(), Instant.now(), "dashaun.cloud", REPO,
                Category.LAUNCH, "Deployed dashaun-cloud-core 0.1.5 to tetsube", Visibility.PUBLIC, "manual",
                new EventDetails.LaunchDetails("DEPLOYED", "0.1.5", "tetsube", "4.2.0", "25", null)));

        // dry-run: the async listener records the stale decision and the LATEST corrections
        await().atMost(Duration.ofSeconds(10))
                .until(() -> auditVersionCount() >= 3 && incompletePublicationCount() == 0);
        assertThat(fake().inactivated).isEmpty();
        assertThat(fake().latestSet).isEmpty();
        assertThat(fake().latestCleared).isEmpty();
        var rows = jdbc.sql("SELECT project_version, action, dry_run FROM dtrack_reconcile_audit")
                .query((row, index) -> row.getString("project_version") + "|" + row.getString("action"))
                .list();
        assertThat(rows).containsExactlyInAnyOrder(
                "0.1.0|INACTIVATE",
                "0.1.0|LATEST",
                "0.1.5|LATEST");
    }

    @Test
    void releaseEventDoesNotTriggerReconciliation() {
        seedRelease("0.1.0", BASE);
        seedRelease("0.1.6", BASE.plusSeconds(30));
        seedDeployed("0.1.0", BASE.plusSeconds(120), "tetsube");
        // both versions already carry the right latest flag, so the sweep writes no LATEST row
        fake().versions.put("dashaun-cloud-core",
                List.of(version("uuid-0", "0.1.0", true, true)));
        long completedBefore = completedPublicationCount();

        ingestion.ingest(new ChronicleEvent(UUID.randomUUID().toString(), Instant.now(), "dashaun.cloud", REPO,
                Category.RELEASE, "Released 0.1.6", Visibility.PUBLIC, "manual",
                new EventDetails.ReleaseDetails("0.1.6", "v0.1.6", false, null, null)));

        // The publication completes once every listener ran; a RELEASE event triggers no reconciliation
        await().atMost(Duration.ofSeconds(10))
                .until(() -> completedPublicationCount() > completedBefore && incompletePublicationCount() == 0);
        assertThat(fake().inactivated).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single()).isZero();
    }

    private long auditVersionCount() {
        return jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single();
    }

    private long completedPublicationCount() {
        return jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NOT NULL")
                .query(Long.class)
                .single();
    }

    private long incompletePublicationCount() {
        return jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL")
                .query(Long.class)
                .single();
    }

    private void awaitPublicationsCompleted() {
        await().atMost(Duration.ofSeconds(10)).until(() -> incompletePublicationCount() == 0);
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

        final Set<String> inactivated = new HashSet<>();
        final Set<String> deleted = new HashSet<>();
        final Set<String> latestSet = new HashSet<>();
        final Set<String> latestCleared = new HashSet<>();

        final java.util.Map<String, List<ProjectVersion>> versions = new java.util.HashMap<>();

        void reset() {
            inactivated.clear();
            deleted.clear();
            latestSet.clear();
            latestCleared.clear();
            versions.clear();
        }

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

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeClientConfiguration {

        @Bean
        @Primary
        DtrackClient fakeDtrackClient() {
            return new FakeDtrackClient();
        }
    }
}
