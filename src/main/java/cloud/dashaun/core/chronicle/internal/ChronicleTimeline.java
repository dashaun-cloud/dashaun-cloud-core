package cloud.dashaun.core.chronicle.internal;

import java.util.List;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
class ChronicleTimeline {

    private final ChronicleStore store;

    ChronicleTimeline(ChronicleStore store) {
        this.store = store;
    }

    Page find(TimelineQuery query, boolean authenticated) {
        var cursor = query.cursor() == null ? null : TimelineCursor.decode(query.cursor());
        var results = store.find(query, cursor, authenticated);
        if (results.size() <= query.limit()) {
            return new Page(results, null);
        }
        var events = List.copyOf(results.subList(0, query.limit()));
        var last = events.getLast();
        return new Page(events, new TimelineCursor(last.timestamp(), last.id()).encode());
    }

    record Page(List<ChronicleEvent> events, @Nullable String nextCursor) {}
}
