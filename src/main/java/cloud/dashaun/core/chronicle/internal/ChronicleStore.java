package cloud.dashaun.core.chronicle.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class ChronicleStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ChronicleStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean insert(ChronicleEvent event) {
        return jdbc.sql("""
                INSERT INTO chronicle_events (id, timestamp, domain, repo, category, summary, visibility, source, details)
                VALUES (:id, :timestamp, :domain, :repo, :category, :summary, :visibility, :source, CAST(:details AS jsonb))
                ON CONFLICT (id) DO NOTHING
                """)
                .param("id", event.id())
                .param("timestamp", event.timestamp().atOffset(ZoneOffset.UTC))
                .param("domain", event.domain())
                .param("repo", event.repo())
                .param("category", event.category().name())
                .param("summary", event.summary())
                .param("visibility", event.visibility().name())
                .param("source", event.source())
                .param("details", json.writeValueAsString(event.details()))
                .update() == 1;
    }

    List<ChronicleEvent> find(TimelineQuery query, @Nullable TimelineCursor cursor, boolean authenticated) {
        var sql = new StringBuilder("""
                SELECT id, timestamp, domain, repo, category, summary, visibility, source, details
                FROM chronicle_events
                WHERE true
                """);
        var parameters = new HashMap<String, Object>();
        if (!authenticated) {
            sql.append(" AND visibility = 'PUBLIC'");
        }
        if (query.domain() != null) {
            sql.append(" AND domain = :domain");
            parameters.put("domain", query.domain());
        }
        if (query.category() != null) {
            sql.append(" AND category = :category");
            parameters.put("category", query.category().name());
        }
        if (query.since() != null) {
            sql.append(" AND timestamp >= :since");
            parameters.put("since", query.since().atOffset(ZoneOffset.UTC));
        }
        if (query.until() != null) {
            sql.append(" AND timestamp < :until");
            parameters.put("until", query.until().atOffset(ZoneOffset.UTC));
        }
        if (cursor != null) {
            sql.append(" AND (timestamp, id) < (:cursorTimestamp, :cursorId)");
            parameters.put("cursorTimestamp", cursor.timestamp().atOffset(ZoneOffset.UTC));
            parameters.put("cursorId", cursor.id());
        }
        sql.append(" ORDER BY timestamp DESC, id DESC LIMIT :fetchSize");
        parameters.put("fetchSize", query.limit() + 1);

        return jdbc.sql(sql.toString()).params(parameters).query(this::readEvent).list();
    }

    private ChronicleEvent readEvent(ResultSet row, int rowNumber) throws SQLException {
        var category = Category.valueOf(row.getString("category"));
        return new ChronicleEvent(row.getString("id"), row.getObject("timestamp", OffsetDateTime.class).toInstant(),
                row.getString("domain"), row.getString("repo"), category, row.getString("summary"),
                Visibility.valueOf(row.getString("visibility")), row.getString("source"),
                json.readValue(row.getString("details"), category.detailsType()));
    }
}
