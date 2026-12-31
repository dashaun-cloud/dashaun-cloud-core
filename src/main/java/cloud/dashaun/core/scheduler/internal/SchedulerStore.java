package cloud.dashaun.core.scheduler.internal;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import cloud.dashaun.core.scheduler.ScheduledWorkItem;
import cloud.dashaun.core.scheduler.ScheduledWorkItem.Status;
import cloud.dashaun.core.scheduler.WorkPriority;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class SchedulerStore {

    private static final String SELECT_COLUMNS = """
            SELECT id, dedupe_key, domain, repository, priority, base_sha, instruction, cve_id, allowed_paths,
                   gpu_units, estimated_cost_usd, actual_cost_usd, human_intervened, status,
                   job_id, dispatch_outbox_id, attempts, max_attempts, last_error, created_at, updated_at
            FROM factory_work_queue
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    SchedulerStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean insertIfAbsent(ScheduledWorkItem item) {
        return jdbc.sql("""
                INSERT INTO factory_work_queue (
                    id, dedupe_key, domain, repository, priority, priority_rank, base_sha, instruction, cve_id, allowed_paths,
                    gpu_units, estimated_cost_usd, actual_cost_usd, human_intervened, status,
                    job_id, dispatch_outbox_id, attempts, max_attempts, last_error, created_at, updated_at
                )
                VALUES (
                    :id, :dedupeKey, :domain, :repository, :priority, :priorityRank, :baseSha, :instruction, :cveId, CAST(:allowedPaths AS jsonb),
                    :gpuUnits, :estimatedCostUsd, :actualCostUsd, :humanIntervened, :status,
                    :jobId, :dispatchOutboxId, :attempts, :maxAttempts, :lastError, :createdAt, :updatedAt
                )
                ON CONFLICT (dedupe_key) DO NOTHING
                """)
                .param("id", item.id())
                .param("dedupeKey", item.dedupeKey())
                .param("domain", item.domain())
                .param("repository", item.repository())
                .param("priority", item.priority().name())
                .param("priorityRank", item.priority().rank())
                .param("baseSha", item.baseSha())
                .param("instruction", item.instruction())
                .param("cveId", item.cveId())
                .param("allowedPaths", json.writeValueAsString(item.allowedPaths()))
                .param("gpuUnits", item.gpuUnits())
                .param("estimatedCostUsd", item.estimatedCostUsd())
                .param("actualCostUsd", item.actualCostUsd())
                .param("humanIntervened", item.humanIntervened())
                .param("status", item.status().name())
                .param("jobId", item.jobId())
                .param("dispatchOutboxId", item.dispatchOutboxId())
                .param("attempts", item.attempts())
                .param("maxAttempts", item.maxAttempts())
                .param("lastError", item.lastError())
                .param("createdAt", item.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", item.updatedAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    Optional<ScheduledWorkItem> findById(String id) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id")
                .param("id", id)
                .query(this::mapItem)
                .optional();
    }

    Optional<ScheduledWorkItem> findByIdForUpdate(String id) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(this::mapItem)
                .optional();
    }

    Optional<ScheduledWorkItem> findByDedupeKey(String dedupeKey) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE dedupe_key = :dedupeKey")
                .param("dedupeKey", dedupeKey)
                .query(this::mapItem)
                .optional();
    }

    List<ScheduledWorkItem> findQueuedOrderedForUpdate() {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE status = 'QUEUED'
                 ORDER BY priority_rank DESC, created_at ASC, id ASC
                 FOR UPDATE SKIP LOCKED
                """)
                .query(this::mapItem)
                .list();
    }

    List<ScheduledWorkItem> findActiveDispatched() {
        return jdbc.sql(SELECT_COLUMNS + " WHERE status = 'DISPATCHED'")
                .query(this::mapItem)
                .list();
    }

    long countAcceptedInWindow(String repository, Instant since) {
        return jdbc.sql("""
                SELECT count(*) FROM factory_work_queue
                WHERE repository = :repository AND status = 'VERIFIED' AND updated_at >= :since
                """)
                .param("repository", repository)
                .param("since", since.atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .single();
    }

    void markDispatched(String id, String jobId, String outboxId, Instant updatedAt) {
        jdbc.sql("""
                UPDATE factory_work_queue
                SET status = 'DISPATCHED', job_id = :jobId, dispatch_outbox_id = :outboxId, updated_at = :updatedAt
                WHERE id = :id
                """)
                .param("jobId", jobId)
                .param("outboxId", outboxId)
                .param("updatedAt", updatedAt.atOffset(ZoneOffset.UTC))
                .param("id", id)
                .update();
    }

    void updateOutcome(
            String id,
            Status status,
            int attempts,
            BigDecimal actualCostUsd,
            boolean humanIntervened,
            @Nullable String lastError,
            Instant updatedAt) {
        jdbc.sql("""
                UPDATE factory_work_queue
                SET status = :status,
                    attempts = :attempts,
                    actual_cost_usd = COALESCE(actual_cost_usd, 0) + :actualCostUsd,
                    human_intervened = human_intervened OR :humanIntervened,
                    last_error = :lastError,
                    updated_at = :updatedAt
                WHERE id = :id
                """)
                .param("status", status.name())
                .param("attempts", attempts)
                .param("actualCostUsd", actualCostUsd)
                .param("humanIntervened", humanIntervened)
                .param("lastError", truncate(lastError, 1024))
                .param("updatedAt", updatedAt.atOffset(ZoneOffset.UTC))
                .param("id", id)
                .update();
    }

    boolean isQuarantined(String repository) {
        return jdbc.sql("SELECT quarantined FROM factory_repo_quarantine WHERE repository = :repository")
                .param("repository", repository)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    int recordRepoFailure(String repository, int threshold, String reason, Instant now) {
        int current = jdbc.sql("SELECT consecutive_failures FROM factory_repo_quarantine WHERE repository = :repository")
                .param("repository", repository)
                .query(Integer.class)
                .optional()
                .orElse(0);
        int next = current + 1;
        boolean quarantine = next >= threshold;
        jdbc.sql("""
                INSERT INTO factory_repo_quarantine (repository, consecutive_failures, quarantined, reason, quarantined_at, updated_at)
                VALUES (:repository, :failures, :quarantined, :reason, :quarantinedAt, :now)
                ON CONFLICT (repository) DO UPDATE SET
                    consecutive_failures = EXCLUDED.consecutive_failures,
                    quarantined = factory_repo_quarantine.quarantined OR EXCLUDED.quarantined,
                    reason = EXCLUDED.reason,
                    quarantined_at = COALESCE(factory_repo_quarantine.quarantined_at, EXCLUDED.quarantined_at),
                    updated_at = EXCLUDED.updated_at
                """)
                .param("repository", repository)
                .param("failures", next)
                .param("quarantined", quarantine)
                .param("reason", truncate(reason, 1024))
                .param("quarantinedAt", quarantine ? now.atOffset(ZoneOffset.UTC) : null)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        return next;
    }

    void resetRepoFailures(String repository, Instant now) {
        jdbc.sql("""
                INSERT INTO factory_repo_quarantine (repository, consecutive_failures, quarantined, reason, quarantined_at, updated_at)
                VALUES (:repository, 0, false, NULL, NULL, :now)
                ON CONFLICT (repository) DO UPDATE SET
                    consecutive_failures = 0,
                    quarantined = false,
                    reason = NULL,
                    quarantined_at = NULL,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("repository", repository)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    List<ScheduledWorkItem> findAll() {
        return jdbc.sql(SELECT_COLUMNS + " ORDER BY created_at ASC").query(this::mapItem).list();
    }

    private ScheduledWorkItem mapItem(ResultSet rs, int rowNum) throws SQLException {
        String[] paths = json.readValue(rs.getString("allowed_paths"), String[].class);
        return new ScheduledWorkItem(
                rs.getString("id"),
                rs.getString("dedupe_key"),
                rs.getString("domain"),
                rs.getString("repository"),
                WorkPriority.valueOf(rs.getString("priority")),
                rs.getString("base_sha"),
                rs.getString("instruction"),
                rs.getString("cve_id"),
                List.of(paths),
                rs.getInt("gpu_units"),
                rs.getBigDecimal("estimated_cost_usd"),
                rs.getBigDecimal("actual_cost_usd"),
                rs.getBoolean("human_intervened"),
                Status.valueOf(rs.getString("status")),
                rs.getString("job_id"),
                rs.getString("dispatch_outbox_id"),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                rs.getString("last_error"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static @Nullable String truncate(@Nullable String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
