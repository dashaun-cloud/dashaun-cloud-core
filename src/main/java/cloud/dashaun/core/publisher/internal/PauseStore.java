package cloud.dashaun.core.publisher.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.publisher.PauseControl;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PauseStore implements PauseControl {

    private final JdbcClient jdbc;
    private final Clock clock;

    PauseStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void pauseGlobal(String reason) {
        upsert(GLOBAL_SCOPE, true, requireReason(reason));
    }

    @Override
    @Transactional
    public void resumeGlobal() {
        upsert(GLOBAL_SCOPE, false, null);
    }

    @Override
    @Transactional
    public void pauseDomain(String domain, String reason) {
        String normalized = normalizeDomain(domain);
        upsert(normalized, true, requireReason(reason));
    }

    @Override
    @Transactional
    public void resumeDomain(String domain) {
        String normalized = normalizeDomain(domain);
        upsert(normalized, false, null);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPaused(String domain) {
        return pauseReason(domain).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> pauseReason(String domain) {
        Optional<String> global = findPausedReason(GLOBAL_SCOPE);
        if (global.isPresent()) {
            return global;
        }
        String normalized = ProjectEntry.normalizeDomain(domain);
        if (normalized.isBlank()) {
            return Optional.empty();
        }
        return findPausedReason(normalized);
    }

    private Optional<String> findPausedReason(String scope) {
        return jdbc.sql("""
                SELECT COALESCE(reason, 'paused')
                FROM factory_pause_state
                WHERE scope = :scope AND paused = true
                """)
                .param("scope", scope)
                .query(String.class)
                .optional();
    }

    private void upsert(String scope, boolean paused, @Nullable String reason) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("""
                INSERT INTO factory_pause_state (scope, paused, reason, updated_at)
                VALUES (:scope, :paused, :reason, :updatedAt)
                ON CONFLICT (scope) DO UPDATE
                SET paused = EXCLUDED.paused,
                    reason = EXCLUDED.reason,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("scope", scope)
                .param("paused", paused)
                .param("reason", reason)
                .param("updatedAt", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    private static String normalizeDomain(String domain) {
        String normalized = ProjectEntry.normalizeDomain(domain);
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("Domain must not be blank");
        }
        return normalized;
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Pause reason must not be blank");
        }
        return reason.trim();
    }
}
