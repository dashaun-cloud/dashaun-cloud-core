package cloud.dashaun.core.scheduler;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

public record ScheduledWorkItem(
        String id,
        String dedupeKey,
        String domain,
        String repository,
        WorkPriority priority,
        String baseSha,
        String instruction,
        @Nullable String cveId,
        List<String> allowedPaths,
        int gpuUnits,
        BigDecimal estimatedCostUsd,
        @Nullable BigDecimal actualCostUsd,
        boolean humanIntervened,
        Status status,
        @Nullable String jobId,
        @Nullable String dispatchOutboxId,
        int attempts,
        int maxAttempts,
        @Nullable String lastError,
        Instant createdAt,
        Instant updatedAt) {

    public enum Status {
        QUEUED,
        DISPATCHED,
        VERIFIED,
        ROLLED_BACK,
        QUARANTINED,
        CANCELLED
    }
}
