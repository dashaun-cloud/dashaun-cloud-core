package cloud.dashaun.core.jobs;

import java.time.Instant;
import java.util.List;

import cloud.dashaun.core.catalog.ProjectEntry;
import org.jspecify.annotations.Nullable;

public record FactoryJob(
        String id,
        String requestId,
        String domain,
        String repository,
        String defaultBranch,
        String buildProfile,
        List<String> checks,
        ProjectEntry.PublisherConfig publisher,
        String baseSha,
        int attempt,
        JobPolicy policy,
        JobState state,
        @Nullable String cfTaskGuid,
        @Nullable String leaseOwner,
        @Nullable Instant leaseExpiresAt,
        boolean cancelRequested,
        @Nullable String cancellationReason,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public FactoryJob {
        checks = List.copyOf(checks);
    }
}
