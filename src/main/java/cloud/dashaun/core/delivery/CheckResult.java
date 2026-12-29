package cloud.dashaun.core.delivery;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

public record CheckResult(
        String jobId,
        String repository,
        int prNumber,
        String baseSha,
        String headSha,
        String checkName,
        boolean passed,
        @Nullable String summary,
        Instant checkedAt) {

    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

    public CheckResult {
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank");
        }
        jobId = jobId.trim();
        if (repository == null || repository.isBlank()) {
            throw new IllegalArgumentException("repository must not be blank");
        }
        repository = repository.trim();
        if (prNumber < 1) {
            throw new IllegalArgumentException("prNumber must be positive");
        }
        baseSha = normalizeSha("baseSha", baseSha);
        headSha = normalizeSha("headSha", headSha);
        if (checkName == null || checkName.isBlank()) {
            throw new IllegalArgumentException("checkName must not be blank");
        }
        checkName = checkName.trim();
    }

    private static String normalizeSha(String field, String sha) {
        if (sha == null || !SHA.matcher(sha.trim().toLowerCase(Locale.ROOT)).matches()) {
            throw new IllegalArgumentException(field + " must be a 40-char hex SHA");
        }
        return sha.trim().toLowerCase(Locale.ROOT);
    }
}
