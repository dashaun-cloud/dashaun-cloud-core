package cloud.dashaun.core.chronicle.internal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.regex.Pattern;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

record TimelineCursor(Instant timestamp, String id) {

    private static final Pattern EVENT_ID = Pattern.compile(ChronicleEvent.ID_PATTERN);

    static TimelineCursor decode(String cursor) {
        try {
            if (cursor.length() > 128) {
                throw new IllegalArgumentException();
            }
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|", -1);
            if (parts.length != 2 || !EVENT_ID.matcher(parts[1]).matches()) {
                throw new IllegalArgumentException();
            }
            return new TimelineCursor(Instant.parse(parts[0]), parts[1]);
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new ResponseStatusException(BAD_REQUEST, "Invalid timeline cursor", ex);
        }
    }

    String encode() {
        String value = timestamp + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
