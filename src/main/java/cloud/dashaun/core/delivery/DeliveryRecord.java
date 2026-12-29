package cloud.dashaun.core.delivery;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

public record DeliveryRecord(
        String jobId,
        String repository,
        int prNumber,
        String verifiedBaseSha,
        String verifiedHeadSha,
        @Nullable String mergeCommitSha,
        String previousHealthySha,
        String workflowName,
        @Nullable Long workflowRunId,
        @Nullable String workflowRunUrl,
        @Nullable String workflowConclusion,
        SmokeStatus smokeStatus,
        @Nullable String smokeSummary,
        @Nullable String recoveryCommitSha,
        @Nullable Long recoveryRunId,
        State state,
        Instant createdAt,
        Instant updatedAt) {

    public enum SmokeStatus {
        PENDING,
        PASSED,
        FAILED
    }

    public enum State {
        VERIFYING,
        MERGED,
        DEPLOYING,
        VERIFIED,
        SMOKE_FAILED,
        RECOVERING,
        ROLLED_BACK,
        STALE
    }
}
