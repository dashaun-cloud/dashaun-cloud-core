package cloud.dashaun.core.dispatch.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.DispatchMessage.DispatchMode;
import cloud.dashaun.core.dispatch.DispatchMessage.Status;
import cloud.dashaun.core.dispatch.SpecialistRole;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class DispatchStore {

    private static final String SELECT_COLUMNS = """
            SELECT id, dedupe_key, job_id, specialist, event_type, correlation_id, payload,
                   dispatch_mode, status, attempts, max_attempts, worker_id, lease_expires_at,
                   next_attempt_at, last_error, created_at, updated_at
            FROM factory_dispatch_outbox
            """;

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;

    DispatchStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean insertIfAbsent(DispatchMessage message) {
        return jdbc.sql("""
                INSERT INTO factory_dispatch_outbox (
                    id, dedupe_key, job_id, specialist, event_type, correlation_id, payload,
                    dispatch_mode, status, attempts, max_attempts, worker_id, lease_expires_at,
                    next_attempt_at, last_error, created_at, updated_at
                )
                VALUES (
                    :id, :dedupeKey, :jobId, :specialist, :eventType, :correlationId, CAST(:payload AS jsonb),
                    :dispatchMode, :status, :attempts, :maxAttempts, :workerId, :leaseExpiresAt,
                    :nextAttemptAt, :lastError, :createdAt, :updatedAt
                )
                ON CONFLICT (dedupe_key) DO NOTHING
                """)
                .param("id", message.id())
                .param("dedupeKey", message.dedupeKey())
                .param("jobId", message.jobId())
                .param("specialist", message.specialist().name())
                .param("eventType", message.eventType())
                .param("correlationId", message.correlationId())
                .param("payload", json.writeValueAsString(message.payload()))
                .param("dispatchMode", message.dispatchMode().name())
                .param("status", message.status().name())
                .param("attempts", message.attempts())
                .param("maxAttempts", message.maxAttempts())
                .param("workerId", message.workerId())
                .param("leaseExpiresAt", toOffset(message.leaseExpiresAt()))
                .param("nextAttemptAt", message.nextAttemptAt().atOffset(ZoneOffset.UTC))
                .param("lastError", message.lastError())
                .param("createdAt", message.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", message.updatedAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    Optional<DispatchMessage> findById(String id) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id")
                .param("id", id)
                .query(this::mapMessage)
                .optional();
    }

    Optional<DispatchMessage> findByIdForUpdate(String id) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(this::mapMessage)
                .optional();
    }

    Optional<DispatchMessage> findByDedupeKey(String dedupeKey) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE dedupe_key = :dedupeKey")
                .param("dedupeKey", dedupeKey)
                .query(this::mapMessage)
                .optional();
    }

    List<DispatchMessage> findByJobId(String jobId) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE job_id = :jobId ORDER BY created_at ASC, id ASC")
                .param("jobId", jobId)
                .query(this::mapMessage)
                .list();
    }

    List<DispatchMessage> findReadyToFlush(Instant now, int batchSize) {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE status IN ('PENDING', 'RETRY_SCHEDULED')
                   AND next_attempt_at <= :now
                 ORDER BY next_attempt_at ASC, created_at ASC
                 LIMIT :batchSize
                 FOR UPDATE SKIP LOCKED
                """)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("batchSize", batchSize)
                .query(this::mapMessage)
                .list();
    }

    List<DispatchMessage> findExpiredInFlight(Instant now) {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE status = 'IN_FLIGHT'
                   AND lease_expires_at IS NOT NULL
                   AND lease_expires_at <= :now
                 ORDER BY lease_expires_at ASC
                 FOR UPDATE SKIP LOCKED
                """)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(this::mapMessage)
                .list();
    }

    void updateState(
            String id,
            DispatchMode mode,
            Status status,
            int attempts,
            int maxAttempts,
            @Nullable String workerId,
            @Nullable Instant leaseExpiresAt,
            Instant nextAttemptAt,
            @Nullable String lastError,
            Instant updatedAt) {
        jdbc.sql("""
                UPDATE factory_dispatch_outbox
                SET dispatch_mode = :mode,
                    status = :status,
                    attempts = :attempts,
                    max_attempts = :maxAttempts,
                    worker_id = :workerId,
                    lease_expires_at = :leaseExpiresAt,
                    next_attempt_at = :nextAttemptAt,
                    last_error = :lastError,
                    updated_at = :updatedAt
                WHERE id = :id
                """)
                .param("mode", mode.name())
                .param("status", status.name())
                .param("attempts", attempts)
                .param("maxAttempts", maxAttempts)
                .param("workerId", workerId)
                .param("leaseExpiresAt", toOffset(leaseExpiresAt))
                .param("nextAttemptAt", nextAttemptAt.atOffset(ZoneOffset.UTC))
                .param("lastError", truncate(lastError, 1024))
                .param("updatedAt", updatedAt.atOffset(ZoneOffset.UTC))
                .param("id", id)
                .update();
    }

    boolean isCompletedInDedupe(String dedupeKey) {
        return jdbc.sql("SELECT count(*) FROM factory_dispatch_dedupe WHERE dedupe_key = :dedupeKey")
                .param("dedupeKey", dedupeKey)
                .query(Long.class)
                .single() > 0;
    }

    void recordDedupeCompletion(
            String dedupeKey,
            String outboxId,
            String jobId,
            SpecialistRole specialist,
            String completedBy,
            Instant completedAt) {
        jdbc.sql("""
                INSERT INTO factory_dispatch_dedupe (dedupe_key, outbox_id, job_id, specialist, completed_by, completed_at)
                VALUES (:dedupeKey, :outboxId, :jobId, :specialist, :completedBy, :completedAt)
                ON CONFLICT (dedupe_key) DO NOTHING
                """)
                .param("dedupeKey", dedupeKey)
                .param("outboxId", outboxId)
                .param("jobId", jobId)
                .param("specialist", specialist.name())
                .param("completedBy", completedBy)
                .param("completedAt", completedAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    private DispatchMessage mapMessage(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> payload = json.readValue(rs.getString("payload"), MAP_TYPE);
        return new DispatchMessage(
                rs.getString("id"),
                rs.getString("dedupe_key"),
                rs.getString("job_id"),
                SpecialistRole.valueOf(rs.getString("specialist")),
                rs.getString("event_type"),
                rs.getString("correlation_id"),
                payload,
                DispatchMode.valueOf(rs.getString("dispatch_mode")),
                Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                rs.getString("worker_id"),
                fromOffset(rs.getObject("lease_expires_at", OffsetDateTime.class)),
                rs.getObject("next_attempt_at", OffsetDateTime.class).toInstant(),
                rs.getString("last_error"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static @Nullable OffsetDateTime toOffset(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant fromOffset(@Nullable OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static @Nullable String truncate(@Nullable String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
