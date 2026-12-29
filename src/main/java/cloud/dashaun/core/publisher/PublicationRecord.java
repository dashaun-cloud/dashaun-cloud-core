package cloud.dashaun.core.publisher;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

public record PublicationRecord(
        String jobId,
        String repository,
        String baseSha,
        String branchName,
        @Nullable String commitSha,
        @Nullable Integer prNumber,
        @Nullable String prUrl,
        Status status,
        @Nullable String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    public enum Status {
        PENDING,
        PUBLISHED,
        REJECTED,
        FAILED
    }
}
