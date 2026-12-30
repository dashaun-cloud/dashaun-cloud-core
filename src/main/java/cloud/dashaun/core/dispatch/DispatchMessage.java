package cloud.dashaun.core.dispatch;

import java.time.Instant;
import java.util.Map;

import org.jspecify.annotations.Nullable;

public record DispatchMessage(
        String id,
        String dedupeKey,
        String jobId,
        SpecialistRole specialist,
        String eventType,
        String correlationId,
        Map<String, Object> payload,
        DispatchMode dispatchMode,
        Status status,
        int attempts,
        int maxAttempts,
        @Nullable String workerId,
        @Nullable Instant leaseExpiresAt,
        Instant nextAttemptAt,
        @Nullable String lastError,
        Instant createdAt,
        Instant updatedAt) {

    public DispatchMessage {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }

    public enum DispatchMode {
        RABBITMQ,
        DIRECT
    }

    public enum Status {
        PENDING,
        PUBLISHED,
        IN_FLIGHT,
        COMPLETED,
        RETRY_SCHEDULED,
        DEAD_LETTERED
    }
}
