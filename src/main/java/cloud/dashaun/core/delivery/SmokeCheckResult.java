package cloud.dashaun.core.delivery;

import java.time.Instant;

public record SmokeCheckResult(boolean passed, int httpStatus, String summary, Instant checkedAt) {
}
