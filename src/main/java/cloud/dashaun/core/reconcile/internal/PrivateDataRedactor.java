package cloud.dashaun.core.reconcile.internal;

import java.util.List;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

final class PrivateDataRedactor {

    private static final String MASK = "[REDACTED]";

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?is)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("(?i)authorization\\s*:\\s*bearer\\s+[A-Za-z0-9._~+/=-]+"),
            Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/=-]{8,}"),
            Pattern.compile("github_pat_[A-Za-z0-9_]{10,}"),
            Pattern.compile("gh[pousr]_[A-Za-z0-9_]{10,}"),
            Pattern.compile("(?i)\\b(password|secret|api[_-]?key|token|client_secret)\\s*[:=]\\s*\\S+"),
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
            Pattern.compile("\\b(?:10\\.(?:\\d{1,3}\\.){2}\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[0-1])\\.\\d{1,3}\\.\\d{1,3}|100\\.(?:6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.\\d{1,3}\\.\\d{1,3})\\b"),
            Pattern.compile("(?i)\\b(?:tetsube|kintsugi|spark-[a-z0-9-]+|juice)(?:\\.[a-z0-9.-]+)?\\b"),
            Pattern.compile("(?i)\\b[a-z0-9-]+\\.(?:internal|local|lan|home\\.arpa)\\b"),
            Pattern.compile("(?i)\\b(?:work_mem|broadcom[-_ ]internal)\\b")
    );

    private PrivateDataRedactor() {
    }

    static String redact(@Nullable String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String sanitized = input;
        for (Pattern pattern : PATTERNS) {
            sanitized = pattern.matcher(sanitized).replaceAll(MASK);
        }
        return sanitized.trim();
    }

    static @Nullable String redactNullable(@Nullable String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        return redact(input);
    }

    static @Nullable String sanitizeUrl(@Nullable String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.trim();
        String redacted = redact(trimmed);
        if (redacted.contains(MASK)) {
            return MASK;
        }
        if (!(redacted.startsWith("https://") || redacted.startsWith("http://"))) {
            return MASK;
        }
        int queryIdx = redacted.indexOf('?');
        return queryIdx >= 0 ? redacted.substring(0, queryIdx) : redacted;
    }
}
