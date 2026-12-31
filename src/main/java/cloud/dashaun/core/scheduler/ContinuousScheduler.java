package cloud.dashaun.core.scheduler;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import cloud.dashaun.core.catalog.ProjectEntry;
import org.jspecify.annotations.Nullable;

public interface ContinuousScheduler {

    EnqueueWorkResult enqueue(WorkRequest request);

    ScheduleCycleResult scheduleNext(Instant now);

    ScheduledWorkItem recordAccepted(String workId, BigDecimal actualCostUsd, boolean humanIntervened);

    ScheduledWorkItem recordRolledBack(String workId, BigDecimal actualCostUsd, boolean humanIntervened, String reason);

    ScheduledWorkItem recordFailure(String workId, BigDecimal actualCostUsd, boolean humanIntervened, String reason);

    void releaseQuarantine(String repository);

    boolean isRepositoryQuarantined(String repository);

    Optional<ScheduledWorkItem> findById(String workId);

    SchedulerMetrics metrics();

    record WorkRequest(
            String dedupeKey,
            String domain,
            WorkPriority priority,
            String baseSha,
            String instruction,
            @Nullable String cveId,
            List<String> allowedPaths,
            int gpuUnits,
            BigDecimal estimatedCostUsd,
            @Nullable Integer maxAttempts) {

        private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

        public WorkRequest {
            if (dedupeKey == null || dedupeKey.isBlank() || dedupeKey.trim().length() > 160) {
                throw new IllegalArgumentException("dedupeKey must be non-blank and at most 160 characters");
            }
            dedupeKey = dedupeKey.trim();
            if (domain == null || domain.isBlank()) {
                throw new IllegalArgumentException("domain must not be blank");
            }
            domain = ProjectEntry.normalizeDomain(domain);
            if (priority == null) {
                throw new IllegalArgumentException("priority must not be null");
            }
            if (baseSha == null || !SHA.matcher(baseSha.trim().toLowerCase(Locale.ROOT)).matches()) {
                throw new IllegalArgumentException("baseSha must be a 40-character hexadecimal Git SHA");
            }
            baseSha = baseSha.trim().toLowerCase(Locale.ROOT);
            if (instruction == null || instruction.isBlank() || instruction.trim().length() > 2000) {
                throw new IllegalArgumentException("instruction must be non-blank and at most 2000 characters");
            }
            instruction = instruction.trim();
            if (cveId != null) {
                cveId = cveId.isBlank() ? null : cveId.trim();
            }
            allowedPaths = allowedPaths == null ? List.of() : allowedPaths.stream()
                    .filter(p -> p != null && !p.isBlank())
                    .map(String::trim)
                    .toList();
            if (gpuUnits < 0 || gpuUnits > 8) {
                throw new IllegalArgumentException("gpuUnits must be between 0 and 8");
            }
            if (estimatedCostUsd == null || estimatedCostUsd.signum() < 0) {
                throw new IllegalArgumentException("estimatedCostUsd must be non-negative");
            }
            if (maxAttempts != null && (maxAttempts < 1 || maxAttempts > 10)) {
                throw new IllegalArgumentException("maxAttempts must be between 1 and 10");
            }
        }
    }

    record EnqueueWorkResult(ScheduledWorkItem item, boolean created) {
    }

    record ScheduleCycleResult(
            List<ScheduledWorkItem> dispatched,
            int skippedDueToBounds,
            int skippedDueToPauseOrQuarantine,
            boolean idle) {
    }

    record SchedulerMetrics(
            long acceptedChanges,
            long rolledBackChanges,
            long quarantinedItems,
            long humanInterventions,
            BigDecimal totalCostUsd,
            BigDecimal costPerAcceptedChangeUsd,
            double interventionRate) {
    }
}
