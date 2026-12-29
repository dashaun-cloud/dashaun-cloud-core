package cloud.dashaun.core.jobs;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

public record JobTransition(
        long id,
        String jobId,
        int attempt,
        @Nullable JobState fromState,
        JobState toState,
        @Nullable String reason,
        Instant occurredAt) {
}
