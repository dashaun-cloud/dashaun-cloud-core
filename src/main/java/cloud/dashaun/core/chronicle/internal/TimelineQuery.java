package cloud.dashaun.core.chronicle.internal;

import java.time.Instant;

import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

record TimelineQuery(@Nullable String domain, @Nullable Category category, @Nullable Instant since,
        @Nullable Instant until, int limit, @Nullable String cursor) {

    TimelineQuery {
        if (since != null && until != null && since.isAfter(until)) {
            throw new ResponseStatusException(BAD_REQUEST, "since must be at or before until");
        }
    }
}
