package cloud.dashaun.core.delivery.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.DeliveryRecord.SmokeStatus;
import cloud.dashaun.core.delivery.DeliveryRecord.State;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DeliveryStore {

    private final JdbcClient jdbc;

    DeliveryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void upsertCheck(CheckResult check) {
        jdbc.sql("""
                INSERT INTO factory_pr_checks (
                    job_id, repository, pr_number, base_sha, head_sha, check_name, passed, summary, checked_at
                )
                VALUES (
                    :jobId, :repository, :prNumber, :baseSha, :headSha, :checkName, :passed, :summary, :checkedAt
                )
                ON CONFLICT (job_id, base_sha, head_sha, check_name) DO UPDATE
                SET passed = EXCLUDED.passed,
                    summary = EXCLUDED.summary,
                    checked_at = EXCLUDED.checked_at
                """)
                .param("jobId", check.jobId())
                .param("repository", check.repository())
                .param("prNumber", check.prNumber())
                .param("baseSha", check.baseSha())
                .param("headSha", check.headSha())
                .param("checkName", check.checkName())
                .param("passed", check.passed())
                .param("summary", check.summary())
                .param("checkedAt", check.checkedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    List<CheckResult> findChecksForRevision(String jobId, String baseSha, String headSha) {
        return jdbc.sql("""
                SELECT job_id, repository, pr_number, base_sha, head_sha, check_name, passed, summary, checked_at
                FROM factory_pr_checks
                WHERE job_id = :jobId AND base_sha = :baseSha AND head_sha = :headSha
                ORDER BY check_name ASC
                """)
                .param("jobId", jobId)
                .param("baseSha", baseSha)
                .param("headSha", headSha)
                .query(this::mapCheck)
                .list();
    }

    boolean acquireMergeLock(String repository, String jobId, Instant now, Instant expiresAt) {
        jdbc.sql("DELETE FROM factory_repository_merge_locks WHERE repository = :repo AND expires_at <= :now")
                .param("repo", repository)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();

        int inserted = jdbc.sql("""
                INSERT INTO factory_repository_merge_locks (repository, holder_job_id, acquired_at, expires_at)
                VALUES (:repo, :jobId, :now, :expiresAt)
                ON CONFLICT (repository) DO NOTHING
                """)
                .param("repo", repository)
                .param("jobId", jobId)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .update();
        if (inserted == 1) {
            return true;
        }
        return jdbc.sql("""
                UPDATE factory_repository_merge_locks
                SET expires_at = :expiresAt
                WHERE repository = :repo AND holder_job_id = :jobId
                """)
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .param("repo", repository)
                .param("jobId", jobId)
                .update() == 1;
    }

    void releaseMergeLock(String repository, String jobId) {
        jdbc.sql("DELETE FROM factory_repository_merge_locks WHERE repository = :repo AND holder_job_id = :jobId")
                .param("repo", repository)
                .param("jobId", jobId)
                .update();
    }

    void upsertDelivery(DeliveryRecord record) {
        jdbc.sql("""
                INSERT INTO factory_deliveries (
                    job_id, repository, pr_number, verified_base_sha, verified_head_sha,
                    merge_commit_sha, previous_healthy_sha, workflow_name, workflow_run_id,
                    workflow_run_url, workflow_conclusion, smoke_status, smoke_summary,
                    recovery_commit_sha, recovery_run_id, state, created_at, updated_at
                )
                VALUES (
                    :jobId, :repository, :prNumber, :verifiedBaseSha, :verifiedHeadSha,
                    :mergeCommitSha, :previousHealthySha, :workflowName, :workflowRunId,
                    :workflowRunUrl, :workflowConclusion, :smokeStatus, :smokeSummary,
                    :recoveryCommitSha, :recoveryRunId, :state, :createdAt, :updatedAt
                )
                ON CONFLICT (job_id) DO UPDATE
                SET verified_base_sha = EXCLUDED.verified_base_sha,
                    verified_head_sha = EXCLUDED.verified_head_sha,
                    merge_commit_sha = EXCLUDED.merge_commit_sha,
                    workflow_run_id = EXCLUDED.workflow_run_id,
                    workflow_run_url = EXCLUDED.workflow_run_url,
                    workflow_conclusion = EXCLUDED.workflow_conclusion,
                    smoke_status = EXCLUDED.smoke_status,
                    smoke_summary = EXCLUDED.smoke_summary,
                    recovery_commit_sha = EXCLUDED.recovery_commit_sha,
                    recovery_run_id = EXCLUDED.recovery_run_id,
                    state = EXCLUDED.state,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("jobId", record.jobId())
                .param("repository", record.repository())
                .param("prNumber", record.prNumber())
                .param("verifiedBaseSha", record.verifiedBaseSha())
                .param("verifiedHeadSha", record.verifiedHeadSha())
                .param("mergeCommitSha", record.mergeCommitSha())
                .param("previousHealthySha", record.previousHealthySha())
                .param("workflowName", record.workflowName())
                .param("workflowRunId", record.workflowRunId())
                .param("workflowRunUrl", record.workflowRunUrl())
                .param("workflowConclusion", record.workflowConclusion())
                .param("smokeStatus", record.smokeStatus().name())
                .param("smokeSummary", record.smokeSummary())
                .param("recoveryCommitSha", record.recoveryCommitSha())
                .param("recoveryRunId", record.recoveryRunId())
                .param("state", record.state().name())
                .param("createdAt", record.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", record.updatedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    Optional<DeliveryRecord> findByJobId(String jobId) {
        return jdbc.sql("""
                SELECT job_id, repository, pr_number, verified_base_sha, verified_head_sha,
                       merge_commit_sha, previous_healthy_sha, workflow_name, workflow_run_id,
                       workflow_run_url, workflow_conclusion, smoke_status, smoke_summary,
                       recovery_commit_sha, recovery_run_id, state, created_at, updated_at
                FROM factory_deliveries
                WHERE job_id = :jobId
                """)
                .param("jobId", jobId)
                .query(this::mapDelivery)
                .optional();
    }

    private CheckResult mapCheck(ResultSet rs, int rowNum) throws SQLException {
        return new CheckResult(
                rs.getString("job_id"),
                rs.getString("repository"),
                rs.getInt("pr_number"),
                rs.getString("base_sha"),
                rs.getString("head_sha"),
                rs.getString("check_name"),
                rs.getBoolean("passed"),
                rs.getString("summary"),
                rs.getObject("checked_at", OffsetDateTime.class).toInstant());
    }

    private DeliveryRecord mapDelivery(ResultSet rs, int rowNum) throws SQLException {
        return new DeliveryRecord(
                rs.getString("job_id"),
                rs.getString("repository"),
                rs.getInt("pr_number"),
                rs.getString("verified_base_sha"),
                rs.getString("verified_head_sha"),
                rs.getString("merge_commit_sha"),
                rs.getString("previous_healthy_sha"),
                rs.getString("workflow_name"),
                rs.getObject("workflow_run_id", Long.class),
                rs.getString("workflow_run_url"),
                rs.getString("workflow_conclusion"),
                SmokeStatus.valueOf(rs.getString("smoke_status")),
                rs.getString("smoke_summary"),
                rs.getString("recovery_commit_sha"),
                rs.getObject("recovery_run_id", Long.class),
                State.valueOf(rs.getString("state")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
