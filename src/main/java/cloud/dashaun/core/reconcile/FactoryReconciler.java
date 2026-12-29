package cloud.dashaun.core.reconcile;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.jobs.JobState;
import org.jspecify.annotations.Nullable;

public interface FactoryReconciler {

    RecordOutcomeResult recordOutcome(
            String jobId,
            @Nullable String summaryOverride,
            ChronicleEvent.Visibility visibility);

    ReconcileResult reconcileEvent(ProjectLink link, LifecycleSignal signal);

    ReconcileResult reconcileFromEvidence(ProjectLink link);

    List<StaleWorkItem> reportStaleWork(Duration maxIdleAge, Instant now);

    ReplayResult replayOutcomesFromCheckpoint(String consumerName, Consumer<OutcomeRecord> handler);

    long checkpointFor(String consumerName);

    enum Outcome {
        VERIFIED,
        ROLLED_BACK,
        CANCELLED,
        QUARANTINED,
        BLOCKED
    }

    enum ReconcileAction {
        UPDATED,
        NO_OP_DUPLICATE,
        IGNORED_OUT_OF_ORDER
    }

    enum StaleReason {
        LEASE_EXPIRED,
        IDLE_EXCEEDED,
        DELIVERY_STALLED
    }

    record OutcomeRecord(
            long seq,
            String jobId,
            Outcome outcome,
            String chronicleEventId,
            Instant eventTimestamp,
            Instant recordedAt) {
    }

    record RecordOutcomeResult(
            OutcomeRecord record,
            boolean newlyRecorded,
            ChronicleEvent chronicleEvent) {
    }

    record ProjectLink(String jobId, String projectItemId, String issueRef) {

        public ProjectLink {
            if (jobId == null || jobId.isBlank()) {
                throw new IllegalArgumentException("jobId must not be blank");
            }
            if (projectItemId == null || projectItemId.isBlank()) {
                throw new IllegalArgumentException("projectItemId must not be blank");
            }
            if (issueRef == null || issueRef.isBlank()) {
                throw new IllegalArgumentException("issueRef must not be blank");
            }
            jobId = jobId.trim();
            projectItemId = projectItemId.trim();
            issueRef = issueRef.trim();
        }
    }

    record LifecycleSignal(String jobId, JobState observedState, Instant observedAt) {

        public LifecycleSignal {
            if (jobId == null || jobId.isBlank()) {
                throw new IllegalArgumentException("jobId must not be blank");
            }
            if (observedState == null) {
                throw new IllegalArgumentException("observedState must not be null");
            }
            if (observedAt == null) {
                throw new IllegalArgumentException("observedAt must not be null");
            }
            jobId = jobId.trim();
        }
    }

    record ReconcileResult(
            String jobId,
            String projectItemId,
            ProjectStatus targetStatus,
            ProjectStatus previousRemoteStatus,
            ReconcileAction action,
            String evidenceDigest,
            String sanitizedNote) {
    }

    record StaleWorkItem(
            String jobId,
            String domain,
            String repository,
            JobState jobState,
            DeliveryRecord.@Nullable State deliveryState,
            StaleReason reason,
            Instant lastUpdatedAt,
            @Nullable Instant leaseExpiresAt,
            String sanitizedSummary) {
    }

    record ReplayResult(
            String consumerName,
            long previousSeq,
            long acknowledgedSeq,
            int replayedCount) {
    }
}
