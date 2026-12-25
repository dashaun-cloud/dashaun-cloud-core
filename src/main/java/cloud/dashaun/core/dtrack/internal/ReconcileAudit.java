package cloud.dashaun.core.dtrack.internal;

import java.time.OffsetDateTime;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Persists every state-changing reconciliation decision, dry runs included. */
@Repository
class ReconcileAudit {

    private final JdbcClient jdbc;

    ReconcileAudit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void record(ReconciliationPolicy.Decision decision, DtrackClient.ProjectVersion version, String action,
            boolean dryRun, String trigger) {
        jdbc.sql("""
                INSERT INTO dtrack_reconcile_audit
                    (project_name, project_version, project_uuid, action, dry_run, production_version,
                     foundation, note)
                VALUES (:projectName, :projectVersion, :projectUuid, :action, :dryRun, :productionVersion,
                        :foundation, :note)
                """)
                .param("projectName", version.name())
                .param("projectVersion", version.version())
                .param("projectUuid", version.uuid())
                .param("action", action)
                .param("dryRun", dryRun)
                .param("productionVersion", decision.productionVersion())
                .param("foundation", decision.foundation())
                .param("note", "[%s] %s".formatted(trigger, decision.note()))
                .update();
    }

    /** Records a decision that does not come from the policy, such as the latest-version flag. */
    void record(String projectName, String projectVersion, String projectUuid, String action, boolean dryRun,
            String note) {
        jdbc.sql("""
                INSERT INTO dtrack_reconcile_audit
                    (project_name, project_version, project_uuid, action, dry_run, production_version,
                     foundation, note)
                VALUES (:projectName, :projectVersion, :projectUuid, :action, :dryRun, NULL, NULL, :note)
                """)
                .param("projectName", projectName)
                .param("projectVersion", projectVersion)
                .param("projectUuid", projectUuid)
                .param("action", action)
                .param("dryRun", dryRun)
                .param("note", "[%s] %s".formatted("latest", note))
                .update();
    }

    long count() {
        return jdbc.sql("SELECT count(*) FROM dtrack_reconcile_audit").query(Long.class).single();
    }

    Map<String, Object> latest() {
        return jdbc.sql("SELECT * FROM dtrack_reconcile_audit ORDER BY id DESC LIMIT 1")
                .query(Map.class)
                .optional()
                .orElse(Map.of());
    }

    OffsetDateTime latestDecidedAt() {
        return jdbc.sql("SELECT max(decided_at) FROM dtrack_reconcile_audit")
                .query(OffsetDateTime.class)
                .single();
    }
}
