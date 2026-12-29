package cloud.dashaun.core.intake.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class IntakeStore {

    private static final String SELECT_COLUMNS = """
            SELECT job_id, domain, base_sha, submitted_by, instruction, change_fingerprint,
                   no_op, no_op_reason, unified_diff, modified_paths, created_at, updated_at
            FROM factory_job_intake
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    IntakeStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void insertIfAbsent(IntakeRecord record) {
        jdbc.sql("""
                INSERT INTO factory_job_intake (
                    job_id, domain, base_sha, submitted_by, instruction, change_fingerprint,
                    no_op, no_op_reason, unified_diff, modified_paths, created_at, updated_at
                )
                VALUES (
                    :jobId, :domain, :baseSha, :submittedBy, :instruction, :changeFingerprint,
                    :noOp, :noOpReason, :unifiedDiff, CAST(:modifiedPaths AS jsonb), :createdAt, :updatedAt
                )
                ON CONFLICT (job_id) DO NOTHING
                """)
                .param("jobId", record.jobId())
                .param("domain", record.domain())
                .param("baseSha", record.baseSha())
                .param("submittedBy", record.submittedBy())
                .param("instruction", record.instruction())
                .param("changeFingerprint", record.changeFingerprint())
                .param("noOp", record.noOp())
                .param("noOpReason", record.noOpReason())
                .param("unifiedDiff", record.unifiedDiff())
                .param("modifiedPaths", json.writeValueAsString(record.modifiedPaths()))
                .param("createdAt", record.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", record.updatedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    Optional<IntakeRecord> findByJobId(String jobId) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE job_id = :jobId")
                .param("jobId", jobId)
                .query(this::mapRecord)
                .optional();
    }

    List<IntakeRecord> findByFingerprint(String domain, String baseSha, String fingerprint) {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE domain = :domain AND base_sha = :baseSha AND change_fingerprint = :fingerprint
                 ORDER BY created_at DESC, job_id DESC
                """)
                .param("domain", domain)
                .param("baseSha", baseSha)
                .param("fingerprint", fingerprint)
                .query(this::mapRecord)
                .list();
    }

    void upsertDiff(String jobId, String domain, String baseSha, String fallbackFingerprint,
            String unifiedDiff, List<String> modifiedPaths, Instant now) {
        jdbc.sql("""
                INSERT INTO factory_job_intake (
                    job_id, domain, base_sha, submitted_by, instruction, change_fingerprint,
                    no_op, no_op_reason, unified_diff, modified_paths, created_at, updated_at
                )
                VALUES (
                    :jobId, :domain, :baseSha, 'system', 'recorded diff', :fingerprint,
                    false, NULL, :unifiedDiff, CAST(:modifiedPaths AS jsonb), :now, :now
                )
                ON CONFLICT (job_id) DO UPDATE SET
                    unified_diff = EXCLUDED.unified_diff,
                    modified_paths = EXCLUDED.modified_paths,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("jobId", jobId)
                .param("domain", domain)
                .param("baseSha", baseSha)
                .param("fingerprint", fallbackFingerprint)
                .param("unifiedDiff", unifiedDiff)
                .param("modifiedPaths", json.writeValueAsString(modifiedPaths))
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    void upsertNoOp(String jobId, String domain, String baseSha, String fallbackFingerprint,
            String reason, Instant now) {
        jdbc.sql("""
                INSERT INTO factory_job_intake (
                    job_id, domain, base_sha, submitted_by, instruction, change_fingerprint,
                    no_op, no_op_reason, unified_diff, modified_paths, created_at, updated_at
                )
                VALUES (
                    :jobId, :domain, :baseSha, 'system', 'no-op outcome', :fingerprint,
                    true, :reason, '', CAST('[]' AS jsonb), :now, :now
                )
                ON CONFLICT (job_id) DO UPDATE SET
                    no_op = true,
                    no_op_reason = EXCLUDED.no_op_reason,
                    unified_diff = '',
                    modified_paths = CAST('[]' AS jsonb),
                    updated_at = EXCLUDED.updated_at
                """)
                .param("jobId", jobId)
                .param("domain", domain)
                .param("baseSha", baseSha)
                .param("fingerprint", fallbackFingerprint)
                .param("reason", reason)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    private IntakeRecord mapRecord(ResultSet rs, int rowNum) throws SQLException {
        String[] paths = json.readValue(rs.getString("modified_paths"), String[].class);
        return new IntakeRecord(
                rs.getString("job_id"),
                rs.getString("domain"),
                rs.getString("base_sha"),
                rs.getString("submitted_by"),
                rs.getString("instruction"),
                rs.getString("change_fingerprint"),
                rs.getBoolean("no_op"),
                rs.getString("no_op_reason"),
                rs.getString("unified_diff"),
                List.of(paths),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    record IntakeRecord(
            String jobId,
            String domain,
            String baseSha,
            String submittedBy,
            String instruction,
            String changeFingerprint,
            boolean noOp,
            @Nullable String noOpReason,
            @Nullable String unifiedDiff,
            List<String> modifiedPaths,
            Instant createdAt,
            Instant updatedAt) {
    }
}
