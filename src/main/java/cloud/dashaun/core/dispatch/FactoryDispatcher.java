package cloud.dashaun.core.dispatch;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

public interface FactoryDispatcher {

    EnqueueResult enqueue(DispatchRequest request);

    FlushSummary flushOutbox(int batchSize);

    ProcessResult processMessage(String outboxId, String workerId);

    int reclaimExpiredLeases(Instant now);

    DispatchMessage replayDeadLettered(String outboxId, int additionalAttempts);

    Optional<DispatchMessage> findById(String outboxId);

    List<DispatchMessage> findByJobId(String jobId);

    BrokerIsolationStatus checkBrokerIsolation();

    record DispatchRequest(
            String dedupeKey,
            String jobId,
            SpecialistRole specialist,
            String eventType,
            String correlationId,
            Map<String, Object> payload,
            @Nullable Integer maxAttempts) {

        public DispatchRequest {
            if (dedupeKey == null || dedupeKey.isBlank() || dedupeKey.trim().length() > 160) {
                throw new IllegalArgumentException("dedupeKey must be non-blank and at most 160 characters");
            }
            if (jobId == null || jobId.isBlank()) {
                throw new IllegalArgumentException("jobId must not be blank");
            }
            if (specialist == null) {
                throw new IllegalArgumentException("specialist must not be null");
            }
            if (eventType == null || eventType.isBlank() || eventType.trim().length() > 64) {
                throw new IllegalArgumentException("eventType must be non-blank and at most 64 characters");
            }
            if (correlationId == null || correlationId.isBlank() || correlationId.trim().length() > 64) {
                throw new IllegalArgumentException("correlationId must be non-blank and at most 64 characters");
            }
            if (maxAttempts != null && (maxAttempts < 1 || maxAttempts > 10)) {
                throw new IllegalArgumentException("maxAttempts must be between 1 and 10");
            }
            dedupeKey = dedupeKey.trim();
            jobId = jobId.trim();
            eventType = eventType.trim();
            correlationId = correlationId.trim();
            payload = payload == null ? Map.of() : Map.copyOf(payload);
        }
    }

    record EnqueueResult(DispatchMessage message, boolean created) {
    }

    record FlushSummary(int publishedToBroker, int executedDirectly, int deduplicated, int deadLettered) {
    }

    enum ProcessOutcome {
        COMPLETED,
        DEDUPLICATED,
        RETRY_SCHEDULED,
        DEAD_LETTERED,
        ALREADY_DEAD_LETTERED,
        LEASE_HELD_BY_OTHER
    }

    record ProcessResult(String outboxId, ProcessOutcome outcome, int attempts, @Nullable String lastError) {
    }

    record BrokerIsolationStatus(boolean brokerEnabled, boolean isolated, String vhost, String username, String reason) {
    }
}
