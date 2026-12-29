package cloud.dashaun.core.publisher.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import cloud.dashaun.core.publisher.PublicationRecord;
import cloud.dashaun.core.publisher.PublicationRecord.Status;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PublicationStore {

    private final JdbcClient jdbc;

    PublicationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean insertPending(PublicationRecord record) {
        return jdbc.sql("""
                INSERT INTO factory_publications (
                    job_id, repository, base_sha, branch_name, commit_sha, pr_number, pr_url,
                    status, failure_reason, created_at, updated_at
                )
                VALUES (
                    :jobId, :repository, :baseSha, :branchName, :commitSha, :prNumber, :prUrl,
                    :status, :failureReason, :createdAt, :updatedAt
                )
                ON CONFLICT (job_id) DO NOTHING
                """)
                .param("jobId", record.jobId())
                .param("repository", record.repository())
                .param("baseSha", record.baseSha())
                .param("branchName", record.branchName())
                .param("commitSha", record.commitSha())
                .param("prNumber", record.prNumber())
                .param("prUrl", record.prUrl())
                .param("status", record.status().name())
                .param("failureReason", record.failureReason())
                .param("createdAt", record.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", record.updatedAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    Optional<PublicationRecord> findByJobId(String jobId) {
        return jdbc.sql("""
                SELECT job_id, repository, base_sha, branch_name, commit_sha, pr_number, pr_url,
                       status, failure_reason, created_at, updated_at
                FROM factory_publications
                WHERE job_id = :jobId
                """)
                .param("jobId", jobId)
                .query(this::map)
                .optional();
    }

    Optional<PublicationRecord> findByJobIdForUpdate(String jobId) {
        return jdbc.sql("""
                SELECT job_id, repository, base_sha, branch_name, commit_sha, pr_number, pr_url,
                       status, failure_reason, created_at, updated_at
                FROM factory_publications
                WHERE job_id = :jobId
                FOR UPDATE
                """)
                .param("jobId", jobId)
                .query(this::map)
                .optional();
    }

    void update(PublicationRecord record) {
        jdbc.sql("""
                UPDATE factory_publications
                SET commit_sha = :commitSha,
                    pr_number = :prNumber,
                    pr_url = :prUrl,
                    status = :status,
                    failure_reason = :failureReason,
                    updated_at = :updatedAt
                WHERE job_id = :jobId
                """)
                .param("commitSha", record.commitSha())
                .param("prNumber", record.prNumber())
                .param("prUrl", record.prUrl())
                .param("status", record.status().name())
                .param("failureReason", record.failureReason())
                .param("updatedAt", record.updatedAt().atOffset(ZoneOffset.UTC))
                .param("jobId", record.jobId())
                .update();
    }

    private PublicationRecord map(ResultSet rs, int rowNum) throws SQLException {
        Integer prNumber = rs.getObject("pr_number", Integer.class);
        return new PublicationRecord(
                rs.getString("job_id"),
                rs.getString("repository"),
                rs.getString("base_sha"),
                rs.getString("branch_name"),
                rs.getString("commit_sha"),
                prNumber,
                rs.getString("pr_url"),
                Status.valueOf(rs.getString("status")),
                rs.getString("failure_reason"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
