package cloud.dashaun.core.jobs.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.jobs.JobTransition;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JobStore {

    private static final String SELECT_COLUMNS = """
            SELECT id, request_id, domain, repository, default_branch, build_profile,
                   checks, publisher, base_sha, attempt, policy, state,
                   cf_task_guid, lease_owner, lease_expires_at,
                   cancel_requested, cancellation_reason, version, created_at, updated_at
            FROM factory_jobs
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JobStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean insert(FactoryJob job) {
        return jdbc.sql("""
                INSERT INTO factory_jobs (
                    id, request_id, domain, repository, default_branch, build_profile,
                    checks, publisher, base_sha, attempt, policy, state,
                    cf_task_guid, lease_owner, lease_expires_at,
                    cancel_requested, cancellation_reason, version, created_at, updated_at
                )
                VALUES (
                    :id, :requestId, :domain, :repository, :defaultBranch, :buildProfile,
                    CAST(:checks AS jsonb), CAST(:publisher AS jsonb), :baseSha, :attempt, CAST(:policy AS jsonb), :state,
                    :cfTaskGuid, :leaseOwner, :leaseExpiresAt,
                    :cancelRequested, :cancellationReason, :version, :createdAt, :updatedAt
                )
                ON CONFLICT (request_id) DO NOTHING
                """)
                .param("id", job.id())
                .param("requestId", job.requestId())
                .param("domain", job.domain())
                .param("repository", job.repository())
                .param("defaultBranch", job.defaultBranch())
                .param("buildProfile", job.buildProfile())
                .param("checks", json.writeValueAsString(job.checks()))
                .param("publisher", json.writeValueAsString(job.publisher()))
                .param("baseSha", job.baseSha())
                .param("attempt", job.attempt())
                .param("policy", json.writeValueAsString(job.policy()))
                .param("state", job.state().name())
                .param("cfTaskGuid", job.cfTaskGuid())
                .param("leaseOwner", job.leaseOwner())
                .param("leaseExpiresAt", toOffset(job.leaseExpiresAt()))
                .param("cancelRequested", job.cancelRequested())
                .param("cancellationReason", job.cancellationReason())
                .param("version", job.version())
                .param("createdAt", job.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", job.updatedAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    Optional<FactoryJob> findById(String jobId) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id")
                .param("id", jobId)
                .query(this::mapJob)
                .optional();
    }

    Optional<FactoryJob> findByIdForUpdate(String jobId) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE id = :id FOR UPDATE")
                .param("id", jobId)
                .query(this::mapJob)
                .optional();
    }

    Optional<FactoryJob> findByRequestId(String requestId) {
        return jdbc.sql(SELECT_COLUMNS + " WHERE request_id = :requestId")
                .param("requestId", requestId)
                .query(this::mapJob)
                .optional();
    }

    List<FactoryJob> findRecent(@Nullable String normalizedDomain, int limit) {
        if (normalizedDomain == null || normalizedDomain.isBlank()) {
            return jdbc.sql(SELECT_COLUMNS + " ORDER BY created_at DESC, id DESC LIMIT :limit")
                    .param("limit", limit)
                    .query(this::mapJob)
                    .list();
        }
        return jdbc.sql(SELECT_COLUMNS + " WHERE domain = :domain ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("domain", normalizedDomain)
                .param("limit", limit)
                .query(this::mapJob)
                .list();
    }

    List<FactoryJob> findActive() {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE state NOT IN ('VERIFIED', 'CANCELLED', 'QUARANTINED', 'ROLLED_BACK')
                 ORDER BY created_at ASC, id ASC
                """)
                .query(this::mapJob)
                .list();
    }

    List<FactoryJob> findRecoverableAfterRestart(Instant now) {
        return jdbc.sql(SELECT_COLUMNS + """
                 WHERE state NOT IN ('VERIFIED', 'CANCELLED', 'QUARANTINED', 'ROLLED_BACK')
                   AND (lease_owner IS NULL OR lease_expires_at IS NULL OR lease_expires_at <= :now)
                 ORDER BY created_at ASC, id ASC
                """)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(this::mapJob)
                .list();
    }

    void update(FactoryJob job, long expectedVersion) {
        int updated = jdbc.sql("""
                UPDATE factory_jobs
                SET attempt = :attempt,
                    state = :state,
                    cf_task_guid = :cfTaskGuid,
                    lease_owner = :leaseOwner,
                    lease_expires_at = :leaseExpiresAt,
                    cancel_requested = :cancelRequested,
                    cancellation_reason = :cancellationReason,
                    version = :newVersion,
                    updated_at = :updatedAt
                WHERE id = :id AND version = :expectedVersion
                """)
                .param("attempt", job.attempt())
                .param("state", job.state().name())
                .param("cfTaskGuid", job.cfTaskGuid())
                .param("leaseOwner", job.leaseOwner())
                .param("leaseExpiresAt", toOffset(job.leaseExpiresAt()))
                .param("cancelRequested", job.cancelRequested())
                .param("cancellationReason", job.cancellationReason())
                .param("newVersion", job.version())
                .param("updatedAt", job.updatedAt().atOffset(ZoneOffset.UTC))
                .param("id", job.id())
                .param("expectedVersion", expectedVersion)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Optimistic lock failure updating job " + job.id());
        }
    }

    void insertTransition(String jobId, int attempt, @Nullable JobState fromState, JobState toState,
            @Nullable String reason, Instant occurredAt) {
        jdbc.sql("""
                INSERT INTO factory_job_transitions (job_id, attempt, from_state, to_state, reason, occurred_at)
                VALUES (:jobId, :attempt, :fromState, :toState, :reason, :occurredAt)
                """)
                .param("jobId", jobId)
                .param("attempt", attempt)
                .param("fromState", fromState == null ? null : fromState.name())
                .param("toState", toState.name())
                .param("reason", reason)
                .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    List<JobTransition> findTransitions(String jobId) {
        return jdbc.sql("""
                SELECT id, job_id, attempt, from_state, to_state, reason, occurred_at
                FROM factory_job_transitions
                WHERE job_id = :jobId
                ORDER BY id ASC
                """)
                .param("jobId", jobId)
                .query(this::mapTransition)
                .list();
    }

    private FactoryJob mapJob(ResultSet rs, int rowNum) throws SQLException {
        String[] checks = json.readValue(rs.getString("checks"), String[].class);
        ProjectEntry.PublisherConfig publisher = json.readValue(
                rs.getString("publisher"), ProjectEntry.PublisherConfig.class);
        JobPolicy policy = json.readValue(rs.getString("policy"), JobPolicy.class);
        return new FactoryJob(
                rs.getString("id"),
                rs.getString("request_id"),
                rs.getString("domain"),
                rs.getString("repository"),
                rs.getString("default_branch"),
                rs.getString("build_profile"),
                List.of(checks),
                publisher,
                rs.getString("base_sha"),
                rs.getInt("attempt"),
                policy,
                JobState.valueOf(rs.getString("state")),
                rs.getString("cf_task_guid"),
                rs.getString("lease_owner"),
                fromOffset(rs.getObject("lease_expires_at", OffsetDateTime.class)),
                rs.getBoolean("cancel_requested"),
                rs.getString("cancellation_reason"),
                rs.getLong("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private JobTransition mapTransition(ResultSet rs, int rowNum) throws SQLException {
        String from = rs.getString("from_state");
        return new JobTransition(
                rs.getLong("id"),
                rs.getString("job_id"),
                rs.getInt("attempt"),
                from == null ? null : JobState.valueOf(from),
                JobState.valueOf(rs.getString("to_state")),
                rs.getString("reason"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant());
    }

    private static @Nullable OffsetDateTime toOffset(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static @Nullable Instant fromOffset(@Nullable OffsetDateTime offsetDateTime) {
        return offsetDateTime == null ? null : offsetDateTime.toInstant();
    }
}
