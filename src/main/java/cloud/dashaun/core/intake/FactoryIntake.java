package cloud.dashaun.core.intake;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.jobs.JobTransition;
import cloud.dashaun.core.publisher.PublicationRecord;
import org.jspecify.annotations.Nullable;

public interface FactoryIntake {

    SubmitResponse submit(FactoryCaller caller, SubmitRequest request);

    JobStatus status(FactoryCaller caller, String jobId);

    List<ProjectSummary> projects(FactoryCaller caller);

    JobDiff diff(FactoryCaller caller, String jobId);

    JobEvidence evidence(FactoryCaller caller, String jobId);

    CancelResult cancel(FactoryCaller caller, String jobId, String reason);

    List<HistoryItem> history(FactoryCaller caller, @Nullable String domain, int limit);

    void recordDiff(String jobId, String unifiedDiff, List<String> modifiedPaths);

    void recordNoOp(String jobId, String reason);

    record SubmitRequest(
            String requestId,
            String domain,
            String baseSha,
            String instruction,
            @Nullable List<String> allowedPaths,
            @Nullable String runtimeSpace,
            @Nullable Integer maxAttempts,
            @Nullable Integer timeoutSeconds) {

        private static final Pattern SHA_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

        public SubmitRequest {
            if (requestId == null || requestId.isBlank() || requestId.trim().length() > 128) {
                throw new IllegalArgumentException("requestId must be non-blank and at most 128 characters");
            }
            requestId = requestId.trim();
            if (domain == null || domain.isBlank() || domain.trim().length() > 253) {
                throw new IllegalArgumentException("domain must be non-blank and at most 253 characters");
            }
            domain = ProjectEntry.normalizeDomain(domain);
            if (baseSha == null || !SHA_PATTERN.matcher(baseSha.trim().toLowerCase(Locale.ROOT)).matches()) {
                throw new IllegalArgumentException("baseSha must be a 40-character hexadecimal Git SHA");
            }
            baseSha = baseSha.trim().toLowerCase(Locale.ROOT);
            if (instruction == null || instruction.isBlank() || instruction.trim().length() > 4000) {
                throw new IllegalArgumentException("instruction must be non-blank and at most 4000 characters");
            }
            instruction = instruction.trim();
            allowedPaths = allowedPaths == null ? null : allowedPaths.stream().map(String::trim).toList();
            if (runtimeSpace != null) {
                runtimeSpace = runtimeSpace.isBlank() ? null : runtimeSpace.trim();
            }
        }
    }

    record SubmitResponse(
            String jobId,
            String requestId,
            String domain,
            JobState state,
            boolean created,
            boolean noOp,
            @Nullable String noOpReason) {
    }

    record ProjectSummary(
            String domain,
            String repository,
            String defaultBranch,
            String buildProfile,
            List<String> checks,
            ProjectEntry.PublisherConfig publisher,
            String policyVersion,
            boolean enabled,
            boolean writable) {
    }

    record JobStatus(
            String jobId,
            String requestId,
            String domain,
            String repository,
            String defaultBranch,
            String baseSha,
            int attempt,
            JobState state,
            boolean cancelRequested,
            @Nullable String cancellationReason,
            @Nullable String submittedBy,
            @Nullable String instruction,
            boolean noOp,
            @Nullable String noOpReason,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery,
            Instant createdAt,
            Instant updatedAt) {
    }

    record JobDiff(
            String jobId,
            String domain,
            String repository,
            String baseSha,
            @Nullable String commitSha,
            @Nullable Integer prNumber,
            @Nullable String prUrl,
            List<String> modifiedPaths,
            @Nullable String unifiedDiff,
            boolean emptyDiff,
            boolean noOp,
            @Nullable String noOpReason) {
    }

    record JobEvidence(
            String jobId,
            String requestId,
            String domain,
            String repository,
            String baseSha,
            JobState state,
            @Nullable String submittedBy,
            boolean noOp,
            @Nullable String noOpReason,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery,
            List<CheckResult> checks,
            List<JobTransition> transitions) {
    }

    record CancelResult(
            String jobId,
            String domain,
            JobState state,
            boolean cancelRequested,
            @Nullable String cancellationReason,
            Instant updatedAt) {
    }

    record HistoryItem(
            String jobId,
            String requestId,
            String domain,
            String repository,
            String baseSha,
            JobState state,
            @Nullable String submittedBy,
            @Nullable String instruction,
            boolean noOp,
            @Nullable Integer prNumber,
            @Nullable String prUrl,
            DeliveryRecord.@Nullable State deliveryState,
            Instant createdAt,
            Instant updatedAt) {
    }
}
