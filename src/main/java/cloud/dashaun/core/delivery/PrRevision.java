package cloud.dashaun.core.delivery;

import java.util.Locale;
import java.util.regex.Pattern;

public record PrRevision(int prNumber, String baseSha, String headSha, boolean open) {

    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

    public PrRevision {
        if (prNumber < 1) {
            throw new IllegalArgumentException("prNumber must be positive");
        }
        baseSha = checkSha("baseSha", baseSha);
        headSha = checkSha("headSha", headSha);
    }

    private static String checkSha(String field, String sha) {
        if (sha == null || !SHA.matcher(sha.trim().toLowerCase(Locale.ROOT)).matches()) {
            throw new IllegalArgumentException(field + " must be a 40-char hex SHA");
        }
        return sha.trim().toLowerCase(Locale.ROOT);
    }
}
