package cloud.dashaun.core.reconcile.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.chronicle.EventDetails.FactoryOutcomeDetails;
import cloud.dashaun.core.chronicle.EventIngestion;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.publisher.PublicationRecord;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import cloud.dashaun.core.reconcile.FactoryReconciler;
import cloud.dashaun.core.reconcile.ProjectStatus;
import cloud.dashaun.core.reconcile.ProjectStatusGateway;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FactoryReconciliationService implements FactoryReconciler {

    private static final String CHRONICLE_SOURCE = "factory-reconcile";
    private static final int MAX_SUMMARY = 1024;

    private final FactoryJobs jobs;
    private final TrustedPrPublisher publisher;
    private final SiteDeliveryCoordinator deliveryCoordinator;
    private final EventIngestion chronicle;
    private final ProjectStatusGateway projectGateway;
    private final ReconcileStore store;
    private final Clock clock;

    FactoryReconciliationService(
            FactoryJobs jobs,
            TrustedPrPublisher publisher,
            SiteDeliveryCoordinator deliveryCoordinator,
            EventIngestion chronicle,
            ProjectStatusGateway projectGateway,
            ReconcileStore store,
            Clock clock) {
        this.jobs = jobs;
        this.publisher = publisher;
        this.deliveryCoordinator = deliveryCoordinator;
        this.chronicle = chronicle;
        this.projectGateway = projectGateway;
        this.store = store;
        this.clock = clock;
    }

    @Override
    @Transactional
    public RecordOutcomeResult recordOutcome(String jobId, @Nullable String summaryOverride, Visibility visibility) {
        FactoryJob job = jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);

        Outcome outcome = resolveOutcome(job, delivery);
        List<CheckResult> checks = loadChecks(job.id(), publication, delivery);
        List<String> passedChecks = checks.stream()
                .filter(CheckResult::passed)
                .map(c -> PrivateDataRedactor.redact(c.checkName()))
                .toList();
        List<String> failedChecks = checks.stream()
                .filter(c -> !c.passed())
                .map(c -> PrivateDataRedactor.redact(c.checkName()))
                .toList();

        String eventId = UUID.nameUUIDFromBytes(
                ("factory-outcome:" + job.id() + ":" + outcome.name()).getBytes(StandardCharsets.UTF_8)).toString();
        Instant eventTimestamp = (delivery != null ? delivery.updatedAt() : job.updatedAt())
                .truncatedTo(ChronoUnit.MICROS);
        String rawSummary = summaryOverride != null && !summaryOverride.isBlank()
                ? summaryOverride
                : defaultSummary(job, outcome, publication, delivery);
        String sanitizedSummary = truncate(PrivateDataRedactor.redact(rawSummary), MAX_SUMMARY);

        String headSha = delivery != null ? delivery.verifiedHeadSha()
                : (publication != null ? publication.commitSha() : null);
        FactoryOutcomeDetails details = new FactoryOutcomeDetails(
                job.id(),
                outcome.name(),
                job.baseSha(),
                headSha,
                delivery != null ? delivery.mergeCommitSha() : null,
                delivery != null ? delivery.recoveryCommitSha() : null,
                publication != null ? publication.prNumber() : (delivery != null ? delivery.prNumber() : null),
                PrivateDataRedactor.sanitizeUrl(publication != null ? publication.prUrl() : null),
                PrivateDataRedactor.sanitizeUrl(delivery != null ? delivery.workflowRunUrl() : null),
                "https://" + job.domain() + "/",
                passedChecks,
                failedChecks);

        ChronicleEvent event = new ChronicleEvent(
                eventId,
                eventTimestamp,
                job.domain(),
                job.repository(),
                Category.FACTORY,
                sanitizedSummary,
                visibility,
                CHRONICLE_SOURCE,
                details);

        chronicle.ingest(event);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean inserted = store.insertOutcomeIfAbsent(job.id(), outcome, eventId, eventTimestamp, now);
        OutcomeRecord record = store.findOutcome(job.id(), outcome)
                .orElseThrow(() -> new IllegalStateException("Outcome record missing after insert: " + job.id()));
        return new RecordOutcomeResult(record, inserted, event);
    }

    @Override
    @Transactional
    public ReconcileResult reconcileEvent(ProjectLink link, LifecycleSignal signal) {
        if (!link.jobId().equals(signal.jobId())) {
            throw new IllegalArgumentException("ProjectLink jobId must match LifecycleSignal jobId");
        }
        FactoryJob job = jobs.findById(link.jobId()).orElseThrow(() -> new JobNotFoundException(link.jobId()));
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);
        List<CheckResult> checks = loadChecks(job.id(), publication, delivery);

        ProjectStatus authoritative = deriveProjectStatus(job, publication, delivery);
        String digest = evidenceDigest(job, publication, delivery, checks);
        ProjectStatus remoteStatus = projectGateway.currentStatus(link.projectItemId());
        Optional<ReconcileStore.ReconciliationRow> existingOpt = store.findReconciliation(job.id());

        int signalRank = statusForJobState(signal.observedState()).rank();
        Instant signalTime = signal.observedAt().truncatedTo(ChronoUnit.MICROS);

        if (existingOpt.isPresent()) {
            ReconcileStore.ReconciliationRow existing = existingOpt.get();
            boolean lowerRank = signalRank < existing.lastEventRank();
            boolean olderAtSameOrLowerRank = signalTime.isBefore(existing.lastEventAt())
                    && signalRank <= existing.lastEventRank();
            if ((lowerRank || olderAtSameOrLowerRank) && remoteStatus == existing.lastAppliedStatus()) {
                return new ReconcileResult(
                        job.id(),
                        link.projectItemId(),
                        existing.lastAppliedStatus(),
                        remoteStatus,
                        ReconcileAction.IGNORED_OUT_OF_ORDER,
                        existing.lastEvidenceDigest(),
                        buildSanitizedNote(link, job, publication, delivery, existing.lastAppliedStatus()));
            }
        }

        return applyReconciliation(link, job, publication, delivery, authoritative, digest, remoteStatus,
                existingOpt.orElse(null), Math.max(signalRank, authoritative.rank()), signalTime);
    }

    @Override
    @Transactional
    public ReconcileResult reconcileFromEvidence(ProjectLink link) {
        FactoryJob job = jobs.findById(link.jobId()).orElseThrow(() -> new JobNotFoundException(link.jobId()));
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);
        List<CheckResult> checks = loadChecks(job.id(), publication, delivery);

        ProjectStatus authoritative = deriveProjectStatus(job, publication, delivery);
        String digest = evidenceDigest(job, publication, delivery, checks);
        ProjectStatus remoteStatus = projectGateway.currentStatus(link.projectItemId());
        ReconcileStore.ReconciliationRow existing = store.findReconciliation(job.id()).orElse(null);
        Instant eventTime = (delivery != null ? delivery.updatedAt() : job.updatedAt()).truncatedTo(ChronoUnit.MICROS);

        return applyReconciliation(link, job, publication, delivery, authoritative, digest, remoteStatus,
                existing, authoritative.rank(), eventTime);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaleWorkItem> reportStaleWork(Duration maxIdleAge, Instant now) {
        if (maxIdleAge == null || maxIdleAge.isNegative() || maxIdleAge.isZero()) {
            throw new IllegalArgumentException("maxIdleAge must be positive");
        }
        Instant cutoff = now.minus(maxIdleAge);
        List<StaleWorkItem> items = new ArrayList<>();
        for (FactoryJob job : jobs.findActive()) {
            DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);
            boolean leaseExpired = job.leaseOwner() != null
                    && job.leaseExpiresAt() != null
                    && !job.leaseExpiresAt().isAfter(now);
            boolean deliveryStalled = delivery != null
                    && delivery.state() != DeliveryRecord.State.VERIFIED
                    && delivery.state() != DeliveryRecord.State.ROLLED_BACK
                    && delivery.updatedAt().isBefore(cutoff);
            boolean idleExceeded = job.updatedAt().isBefore(cutoff);

            if (leaseExpired) {
                items.add(staleItem(job, delivery, StaleReason.LEASE_EXPIRED,
                        "Active lease expired for job " + job.id() + " in state " + job.state()));
            } else if (deliveryStalled) {
                String summary = delivery.smokeSummary() != null ? delivery.smokeSummary() : delivery.state().name();
                items.add(staleItem(job, delivery, StaleReason.DELIVERY_STALLED,
                        "Delivery stalled in " + delivery.state() + " for job " + job.id() + ": " + summary));
            } else if (idleExceeded) {
                String reason = job.cancellationReason() != null ? " (" + job.cancellationReason() + ")" : "";
                items.add(staleItem(job, delivery, StaleReason.IDLE_EXCEEDED,
                        "Job " + job.id() + " exceeded idle window in state " + job.state() + reason));
            }
        }
        return List.copyOf(items);
    }

    @Override
    public ReplayResult replayOutcomesFromCheckpoint(String consumerName, Consumer<OutcomeRecord> handler) {
        if (consumerName == null || consumerName.isBlank()) {
            throw new IllegalArgumentException("consumerName must not be blank");
        }
        String normalizedConsumer = consumerName.trim();
        long previous = store.readCheckpoint(normalizedConsumer);
        List<OutcomeRecord> pending = store.findOutcomesAfterSeq(previous);
        long acked = previous;
        int replayed = 0;
        for (OutcomeRecord record : pending) {
            handler.accept(record);
            acked = record.seq();
            store.writeCheckpoint(normalizedConsumer, acked, clock.instant().truncatedTo(ChronoUnit.MICROS));
            replayed++;
        }
        return new ReplayResult(normalizedConsumer, previous, acked, replayed);
    }

    @Override
    @Transactional(readOnly = true)
    public long checkpointFor(String consumerName) {
        if (consumerName == null || consumerName.isBlank()) {
            throw new IllegalArgumentException("consumerName must not be blank");
        }
        return store.readCheckpoint(consumerName.trim());
    }

    private ReconcileResult applyReconciliation(
            ProjectLink link,
            FactoryJob job,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery,
            ProjectStatus targetStatus,
            String digest,
            ProjectStatus remoteStatus,
            ReconcileStore.@Nullable ReconciliationRow existing,
            int eventRank,
            Instant eventTime) {
        String note = buildSanitizedNote(link, job, publication, delivery, targetStatus);
        boolean unchanged = existing != null
                && existing.lastAppliedStatus() == targetStatus
                && existing.lastEvidenceDigest().equals(digest)
                && remoteStatus == targetStatus;
        if (unchanged) {
            return new ReconcileResult(
                    job.id(),
                    link.projectItemId(),
                    targetStatus,
                    remoteStatus,
                    ReconcileAction.NO_OP_DUPLICATE,
                    digest,
                    note);
        }

        if (remoteStatus != targetStatus) {
            projectGateway.updateStatus(link.projectItemId(), targetStatus, note);
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int persistedRank = existing == null ? eventRank : Math.max(existing.lastEventRank(), eventRank);
        Instant persistedTime = existing == null || !eventTime.isBefore(existing.lastEventAt())
                ? eventTime : existing.lastEventAt();
        store.upsertReconciliation(new ReconcileStore.ReconciliationRow(
                job.id(),
                link.projectItemId(),
                link.issueRef(),
                targetStatus,
                persistedRank,
                persistedTime,
                digest,
                now));
        return new ReconcileResult(
                job.id(),
                link.projectItemId(),
                targetStatus,
                remoteStatus,
                ReconcileAction.UPDATED,
                digest,
                note);
    }

    private List<CheckResult> loadChecks(
            String jobId, @Nullable PublicationRecord publication, @Nullable DeliveryRecord delivery) {
        if (delivery != null) {
            return deliveryCoordinator.checksForRevision(
                    jobId, delivery.verifiedBaseSha(), delivery.verifiedHeadSha());
        }
        if (publication != null && publication.commitSha() != null) {
            return deliveryCoordinator.checksForRevision(jobId, publication.baseSha(), publication.commitSha());
        }
        return List.of();
    }

    private static Outcome resolveOutcome(FactoryJob job, @Nullable DeliveryRecord delivery) {
        if (delivery != null) {
            if (delivery.state() == DeliveryRecord.State.ROLLED_BACK) {
                return Outcome.ROLLED_BACK;
            }
            if (delivery.state() == DeliveryRecord.State.SMOKE_FAILED || delivery.state() == DeliveryRecord.State.STALE) {
                return Outcome.BLOCKED;
            }
        }
        return switch (job.state()) {
            case VERIFIED -> {
                if (delivery != null && delivery.state() != DeliveryRecord.State.VERIFIED) {
                    throw new IllegalStateException(
                            "Cannot record VERIFIED outcome while delivery is in state " + delivery.state());
                }
                yield Outcome.VERIFIED;
            }
            case ROLLED_BACK -> Outcome.ROLLED_BACK;
            case CANCELLED -> Outcome.CANCELLED;
            case QUARANTINED -> Outcome.QUARANTINED;
            case BLOCKED -> Outcome.BLOCKED;
            default -> throw new IllegalStateException(
                    "Job " + job.id() + " is not in a recordable outcome state: " + job.state());
        };
    }

    private static ProjectStatus deriveProjectStatus(
            FactoryJob job, @Nullable PublicationRecord publication, @Nullable DeliveryRecord delivery) {
        if (delivery != null) {
            switch (delivery.state()) {
                case VERIFIED -> {
                    if (job.state() == JobState.VERIFIED) {
                        return ProjectStatus.VERIFIED;
                    }
                    return ProjectStatus.DEPLOYING;
                }
                case SMOKE_FAILED, ROLLED_BACK, STALE, RECOVERING -> {
                    return ProjectStatus.BLOCKED;
                }
                case MERGED, DEPLOYING -> {
                    return ProjectStatus.DEPLOYING;
                }
                case VERIFYING -> {
                    return ProjectStatus.REVIEWING;
                }
            }
        }
        ProjectStatus fromJob = statusForJobState(job.state());
        if (fromJob.rank() < ProjectStatus.REVIEWING.rank()
                && publication != null
                && publication.status() == PublicationRecord.Status.PUBLISHED) {
            return ProjectStatus.REVIEWING;
        }
        return fromJob;
    }

    private static ProjectStatus statusForJobState(JobState state) {
        return switch (state) {
            case RECEIVED, PLANNED, QUEUED, RETRY_PENDING -> ProjectStatus.READY;
            case RUNNING, VALIDATING -> ProjectStatus.RUNNING;
            case REVIEWING -> ProjectStatus.REVIEWING;
            case MERGING, DEPLOYING -> ProjectStatus.DEPLOYING;
            case VERIFIED -> ProjectStatus.VERIFIED;
            case BLOCKED, CANCELLED, QUARANTINED, ROLLED_BACK -> ProjectStatus.BLOCKED;
        };
    }

    private static StaleWorkItem staleItem(
            FactoryJob job, @Nullable DeliveryRecord delivery, StaleReason reason, String rawSummary) {
        return new StaleWorkItem(
                job.id(),
                job.domain(),
                job.repository(),
                job.state(),
                delivery != null ? delivery.state() : null,
                reason,
                job.updatedAt(),
                job.leaseExpiresAt(),
                PrivateDataRedactor.redact(rawSummary));
    }

    private static String defaultSummary(
            FactoryJob job,
            Outcome outcome,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery) {
        StringBuilder sb = new StringBuilder();
        sb.append("Factory job ").append(job.id())
                .append(" ").append(outcome.name().toLowerCase())
                .append(" for ").append(job.domain());
        if (publication != null && publication.prNumber() != null) {
            sb.append(" (PR #").append(publication.prNumber()).append(")");
        }
        if (delivery != null && delivery.mergeCommitSha() != null) {
            sb.append(" merge ").append(delivery.mergeCommitSha(), 0, 8);
        }
        return sb.toString();
    }

    private static String buildSanitizedNote(
            ProjectLink link,
            FactoryJob job,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery,
            ProjectStatus status) {
        StringBuilder sb = new StringBuilder();
        sb.append(link.issueRef()).append(" -> ").append(status.displayName())
                .append(" | job=").append(job.id())
                .append(" | base=").append(job.baseSha(), 0, 8);
        if (publication != null && publication.prNumber() != null) {
            sb.append(" | pr=#").append(publication.prNumber());
        }
        if (delivery != null && delivery.mergeCommitSha() != null) {
            sb.append(" | merge=").append(delivery.mergeCommitSha(), 0, 8);
        }
        if (delivery != null && delivery.workflowRunUrl() != null) {
            sb.append(" | run=").append(PrivateDataRedactor.sanitizeUrl(delivery.workflowRunUrl()));
        }
        return PrivateDataRedactor.redact(sb.toString());
    }

    private static String evidenceDigest(
            FactoryJob job,
            @Nullable PublicationRecord publication,
            @Nullable DeliveryRecord delivery,
            List<CheckResult> checks) {
        String payload = String.join("|",
                job.id(),
                job.state().name(),
                job.baseSha(),
                publication == null ? "" : publication.status().name() + ":" + publication.commitSha(),
                delivery == null ? "" : delivery.state().name() + ":" + delivery.mergeCommitSha() + ":" + delivery.smokeStatus(),
                String.valueOf(checks.stream().filter(CheckResult::passed).count()),
                String.valueOf(checks.stream().filter(c -> !c.passed()).count()));
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String truncate(String value, int maxLen) {
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
