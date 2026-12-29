package cloud.dashaun.core.reconcile.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import cloud.dashaun.core.reconcile.FactoryReconciler.Outcome;
import cloud.dashaun.core.reconcile.FactoryReconciler.OutcomeRecord;
import cloud.dashaun.core.reconcile.ProjectStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ReconcileStore {

    private final JdbcClient jdbc;

    ReconcileStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean insertOutcomeIfAbsent(
            String jobId,
            Outcome outcome,
            String chronicleEventId,
            Instant eventTimestamp,
            Instant recordedAt) {
        return jdbc.sql("""
                INSERT INTO factory_outcome_records (job_id, outcome, chronicle_event_id, event_timestamp, recorded_at)
                VALUES (:jobId, :outcome, :chronicleEventId, :eventTimestamp, :recordedAt)
                ON CONFLICT (job_id, outcome) DO NOTHING
                """)
                .param("jobId", jobId)
                .param("outcome", outcome.name())
                .param("chronicleEventId", chronicleEventId)
                .param("eventTimestamp", eventTimestamp.atOffset(ZoneOffset.UTC))
                .param("recordedAt", recordedAt.atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    Optional<OutcomeRecord> findOutcome(String jobId, Outcome outcome) {
        return jdbc.sql("""
                SELECT seq, job_id, outcome, chronicle_event_id, event_timestamp, recorded_at
                FROM factory_outcome_records
                WHERE job_id = :jobId AND outcome = :outcome
                """)
                .param("jobId", jobId)
                .param("outcome", outcome.name())
                .query(this::mapOutcome)
                .optional();
    }

    List<OutcomeRecord> findOutcomesAfterSeq(long lastSeq) {
        return jdbc.sql("""
                SELECT seq, job_id, outcome, chronicle_event_id, event_timestamp, recorded_at
                FROM factory_outcome_records
                WHERE seq > :lastSeq
                ORDER BY seq ASC
                """)
                .param("lastSeq", lastSeq)
                .query(this::mapOutcome)
                .list();
    }

    Optional<ReconciliationRow> findReconciliation(String jobId) {
        return jdbc.sql("""
                SELECT job_id, project_item_id, issue_ref, last_applied_status,
                       last_event_rank, last_event_at, last_evidence_digest, last_reconciled_at
                FROM factory_project_reconciliations
                WHERE job_id = :jobId
                """)
                .param("jobId", jobId)
                .query(this::mapReconciliation)
                .optional();
    }

    void upsertReconciliation(ReconciliationRow row) {
        jdbc.sql("""
                INSERT INTO factory_project_reconciliations (
                    job_id, project_item_id, issue_ref, last_applied_status,
                    last_event_rank, last_event_at, last_evidence_digest, last_reconciled_at
                )
                VALUES (
                    :jobId, :projectItemId, :issueRef, :lastAppliedStatus,
                    :lastEventRank, :lastEventAt, :lastEvidenceDigest, :lastReconciledAt
                )
                ON CONFLICT (job_id) DO UPDATE SET
                    project_item_id = EXCLUDED.project_item_id,
                    issue_ref = EXCLUDED.issue_ref,
                    last_applied_status = EXCLUDED.last_applied_status,
                    last_event_rank = EXCLUDED.last_event_rank,
                    last_event_at = EXCLUDED.last_event_at,
                    last_evidence_digest = EXCLUDED.last_evidence_digest,
                    last_reconciled_at = EXCLUDED.last_reconciled_at
                """)
                .param("jobId", row.jobId())
                .param("projectItemId", row.projectItemId())
                .param("issueRef", row.issueRef())
                .param("lastAppliedStatus", row.lastAppliedStatus().name())
                .param("lastEventRank", row.lastEventRank())
                .param("lastEventAt", row.lastEventAt().atOffset(ZoneOffset.UTC))
                .param("lastEvidenceDigest", row.lastEvidenceDigest())
                .param("lastReconciledAt", row.lastReconciledAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    long readCheckpoint(String consumerName) {
        return jdbc.sql("""
                SELECT last_seq FROM factory_reconcile_checkpoints WHERE consumer_name = :consumerName
                """)
                .param("consumerName", consumerName)
                .query(Long.class)
                .optional()
                .orElse(0L);
    }

    void writeCheckpoint(String consumerName, long lastSeq, Instant updatedAt) {
        jdbc.sql("""
                INSERT INTO factory_reconcile_checkpoints (consumer_name, last_seq, updated_at)
                VALUES (:consumerName, :lastSeq, :updatedAt)
                ON CONFLICT (consumer_name) DO UPDATE SET
                    last_seq = GREATEST(factory_reconcile_checkpoints.last_seq, EXCLUDED.last_seq),
                    updated_at = EXCLUDED.updated_at
                """)
                .param("consumerName", consumerName)
                .param("lastSeq", lastSeq)
                .param("updatedAt", updatedAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    private OutcomeRecord mapOutcome(ResultSet rs, int rowNum) throws SQLException {
        return new OutcomeRecord(
                rs.getLong("seq"),
                rs.getString("job_id"),
                Outcome.valueOf(rs.getString("outcome")),
                rs.getString("chronicle_event_id"),
                rs.getObject("event_timestamp", OffsetDateTime.class).toInstant(),
                rs.getObject("recorded_at", OffsetDateTime.class).toInstant());
    }

    private ReconciliationRow mapReconciliation(ResultSet rs, int rowNum) throws SQLException {
        return new ReconciliationRow(
                rs.getString("job_id"),
                rs.getString("project_item_id"),
                rs.getString("issue_ref"),
                ProjectStatus.valueOf(rs.getString("last_applied_status")),
                rs.getInt("last_event_rank"),
                rs.getObject("last_event_at", OffsetDateTime.class).toInstant(),
                rs.getString("last_evidence_digest"),
                rs.getObject("last_reconciled_at", OffsetDateTime.class).toInstant());
    }

    record ReconciliationRow(
            String jobId,
            String projectItemId,
            String issueRef,
            ProjectStatus lastAppliedStatus,
            int lastEventRank,
            Instant lastEventAt,
            String lastEvidenceDigest,
            Instant lastReconciledAt) {
    }
}
