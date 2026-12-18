package cloud.dashaun.core.chronicle.internal;

import java.math.BigDecimal;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class SecurityMetrics {

    private final JdbcClient jdbc;

    SecurityMetrics(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Rollup rollup(boolean authenticated) {
        return jdbc.sql("""
                WITH visible_events AS (
                    SELECT id, timestamp, domain, repo,
                           details ->> 'cveId' AS cve_id,
                           details ->> 'affectedArtifact' AS artifact,
                           details ->> 'status' AS status,
                           CAST(details ->> 'publishedAt' AS timestamptz) AS published_at,
                           CAST(details ->> 'resolvedAt' AS timestamptz) AS resolved_at
                    FROM chronicle_events
                    WHERE category = 'SECURITY' AND (:authenticated OR visibility = 'PUBLIC')
                ),
                current_findings AS (
                    SELECT DISTINCT ON (domain, repo, cve_id, artifact) status
                    FROM visible_events
                    ORDER BY domain, repo, cve_id, artifact, timestamp DESC, id DESC
                )
                SELECT count(*) FILTER (WHERE status = 'AVOIDED') AS avoided,
                       count(*) FILTER (WHERE status = 'PATCHED') AS patched,
                       (SELECT count(*) FROM current_findings WHERE status = 'DETECTED') AS detected,
                       (SELECT count(*) FROM current_findings WHERE status = 'PR_OPENED') AS pr_opened,
                       avg(extract(epoch FROM (resolved_at - published_at)))
                           FILTER (WHERE status = 'PATCHED' AND resolved_at >= published_at) AS average_seconds
                FROM visible_events
                """).param("authenticated", authenticated)
                .query((row, index) -> new Rollup(row.getLong("avoided"), row.getLong("patched"),
                        row.getLong("detected"), row.getLong("pr_opened"),
                        row.getBigDecimal("average_seconds")))
                .single();
    }

    record Rollup(long avoided, long patched, long detected, long prOpened,
            @Nullable BigDecimal averagePublishToPatchSeconds) {}
}
