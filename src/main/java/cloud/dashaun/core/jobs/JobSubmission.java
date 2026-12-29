package cloud.dashaun.core.jobs;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

public record JobSubmission(
        String requestId,
        String domain,
        String baseSha,
        JobPolicy policy) {

    private static final Pattern SHA_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

    public JobSubmission {
        if (requestId == null || requestId.isBlank() || requestId.trim().length() > 128) {
            throw new IllegalArgumentException("requestId must be non-blank and at most 128 characters");
        }
        requestId = requestId.trim();
        if (domain == null || domain.isBlank() || domain.trim().length() > 253) {
            throw new IllegalArgumentException("domain must be non-blank and at most 253 characters");
        }
        domain = domain.trim();
        if (baseSha == null || !SHA_PATTERN.matcher(baseSha.trim().toLowerCase(Locale.ROOT)).matches()) {
            throw new IllegalArgumentException("baseSha must be a 40-character hexadecimal Git SHA");
        }
        baseSha = baseSha.trim().toLowerCase(Locale.ROOT);
        Objects.requireNonNull(policy, "policy must not be null");
    }
}
