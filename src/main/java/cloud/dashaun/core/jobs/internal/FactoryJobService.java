package cloud.dashaun.core.jobs.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.InvalidJobTransitionException;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.jobs.JobSubmission;
import cloud.dashaun.core.jobs.JobTransition;
import cloud.dashaun.core.jobs.SubmitResult;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FactoryJobService implements FactoryJobs {

    private final ProjectCatalog catalog;
    private final JobStore store;
    private final Clock clock;

    FactoryJobService(ProjectCatalog catalog, JobStore store, Clock clock) {
        this.catalog = catalog;
        this.store = store;
        this.clock = clock;
    }

    @Override
    @Transactional
    public SubmitResult submit(JobSubmission submission) {
        Optional<FactoryJob> existing = store.findByRequestId(submission.requestId());
        if (existing.isPresent()) {
            return new SubmitResult(existing.get(), false);
        }

        ProjectEntry project = catalog.requireEnabled(submission.domain());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        FactoryJob candidate = new FactoryJob(
                UUID.randomUUID().toString(),
                submission.requestId(),
                project.domain(),
                project.repository(),
                project.defaultBranch(),
                project.buildProfile(),
                project.checks(),
                project.publisher(),
                submission.baseSha(),
                1,
                submission.policy(),
                JobState.RECEIVED,
                null,
                null,
                null,
                false,
                null,
                0L,
                now,
                now);

        if (store.insert(candidate)) {
            store.insertTransition(candidate.id(), candidate.attempt(), null, JobState.RECEIVED, "submitted", now);
            return new SubmitResult(candidate, true);
        }

        FactoryJob winner = store.findByRequestId(submission.requestId())
                .orElseThrow(() -> new IllegalStateException("Duplicate submission vanished: " + submission.requestId()));
        return new SubmitResult(winner, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FactoryJob> findById(String jobId) {
        return store.findById(jobId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FactoryJob> findByRequestId(String requestId) {
        return store.findByRequestId(requestId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FactoryJob> findRecent(@Nullable String domain, int limit) {
        if (limit < 1 || limit > 200) {
            throw new IllegalArgumentException("limit must be between 1 and 200");
        }
        String normalized = domain == null || domain.isBlank() ? null : ProjectEntry.normalizeDomain(domain);
        return store.findRecent(normalized, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FactoryJob> findActive() {
        return store.findActive();
    }

    @Override
    @Transactional(readOnly = true)
    public List<FactoryJob> findRecoverableAfterRestart(Instant now) {
        return store.findRecoverableAfterRestart(now);
    }

    @Override
    @Transactional
    public FactoryJob transition(String jobId, JobState targetState, @Nullable String reason) {
        FactoryJob current = lockJob(jobId);
        if (!current.state().canTransitionTo(targetState)) {
            throw new InvalidJobTransitionException(
                    "Cannot transition job " + jobId + " from " + current.state() + " to " + targetState);
        }
        if (current.cancelRequested() && targetState != JobState.CANCELLED && targetState != JobState.ROLLED_BACK) {
            throw new InvalidJobTransitionException(
                    "Job " + jobId + " has cancellation requested and cannot advance to " + targetState);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean clearLease = targetState.isTerminal()
                || targetState == JobState.RETRY_PENDING
                || targetState == JobState.BLOCKED;
        FactoryJob updated = new FactoryJob(
                current.id(),
                current.requestId(),
                current.domain(),
                current.repository(),
                current.defaultBranch(),
                current.buildProfile(),
                current.checks(),
                current.publisher(),
                current.baseSha(),
                current.attempt(),
                current.policy(),
                targetState,
                current.cfTaskGuid(),
                clearLease ? null : current.leaseOwner(),
                clearLease ? null : current.leaseExpiresAt(),
                current.cancelRequested() || targetState == JobState.CANCELLED,
                current.cancellationReason() != null ? current.cancellationReason()
                        : (targetState == JobState.CANCELLED ? reason : null),
                current.version() + 1,
                current.createdAt(),
                now);
        store.update(updated, current.version());
        store.insertTransition(jobId, updated.attempt(), current.state(), targetState, reason, now);
        return updated;
    }

    @Override
    @Transactional
    public FactoryJob claimLease(String jobId, String leaseOwner, Duration ttl, @Nullable String cfTaskGuid) {
        if (leaseOwner == null || leaseOwner.isBlank()) {
            throw new IllegalArgumentException("leaseOwner must not be blank");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Lease TTL must be positive");
        }

        FactoryJob current = lockJob(jobId);
        if (current.state().isTerminal() || current.cancelRequested()) {
            throw new InvalidJobTransitionException(
                    "Cannot lease job " + jobId + " in state " + current.state());
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean heldByOther = current.leaseOwner() != null
                && !current.leaseOwner().equals(leaseOwner)
                && current.leaseExpiresAt() != null
                && current.leaseExpiresAt().isAfter(now);
        if (heldByOther) {
            throw new InvalidJobTransitionException(
                    "Job " + jobId + " is actively leased by " + current.leaseOwner());
        }

        JobState nextState = current.state().isInFlight() ? current.state() : JobState.RUNNING;
        if (nextState != current.state() && !current.state().canTransitionTo(nextState)) {
            throw new InvalidJobTransitionException(
                    "Cannot lease job " + jobId + " from state " + current.state());
        }

        FactoryJob updated = new FactoryJob(
                current.id(),
                current.requestId(),
                current.domain(),
                current.repository(),
                current.defaultBranch(),
                current.buildProfile(),
                current.checks(),
                current.publisher(),
                current.baseSha(),
                current.attempt(),
                current.policy(),
                nextState,
                cfTaskGuid != null ? cfTaskGuid : current.cfTaskGuid(),
                leaseOwner.trim(),
                now.plus(ttl),
                current.cancelRequested(),
                current.cancellationReason(),
                current.version() + 1,
                current.createdAt(),
                now);
        store.update(updated, current.version());

        if (nextState != current.state()) {
            store.insertTransition(jobId, updated.attempt(), current.state(), nextState, "leased by " + leaseOwner.trim(), now);
        } else if (current.leaseOwner() == null || !current.leaseOwner().equals(leaseOwner.trim())) {
            store.insertTransition(jobId, updated.attempt(), current.state(), nextState, "lease reclaimed by " + leaseOwner.trim(), now);
        }
        return updated;
    }

    @Override
    @Transactional
    public FactoryJob requestCancellation(String jobId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Cancellation reason must not be blank");
        }
        FactoryJob current = lockJob(jobId);
        if (current.state() == JobState.CANCELLED) {
            return current;
        }
        if (current.state().isTerminal()) {
            throw new InvalidJobTransitionException(
                    "Cannot cancel terminal job " + jobId + " in state " + current.state());
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String trimmedReason = reason.trim();
        if (!current.state().isInFlight()) {
            FactoryJob cancelled = new FactoryJob(
                    current.id(),
                    current.requestId(),
                    current.domain(),
                    current.repository(),
                    current.defaultBranch(),
                    current.buildProfile(),
                    current.checks(),
                    current.publisher(),
                    current.baseSha(),
                    current.attempt(),
                    current.policy(),
                    JobState.CANCELLED,
                    current.cfTaskGuid(),
                    null,
                    null,
                    true,
                    trimmedReason,
                    current.version() + 1,
                    current.createdAt(),
                    now);
            store.update(cancelled, current.version());
            store.insertTransition(jobId, cancelled.attempt(), current.state(), JobState.CANCELLED, trimmedReason, now);
            return cancelled;
        }

        if (current.cancelRequested()) {
            return current;
        }

        FactoryJob marked = new FactoryJob(
                current.id(),
                current.requestId(),
                current.domain(),
                current.repository(),
                current.defaultBranch(),
                current.buildProfile(),
                current.checks(),
                current.publisher(),
                current.baseSha(),
                current.attempt(),
                current.policy(),
                current.state(),
                current.cfTaskGuid(),
                current.leaseOwner(),
                current.leaseExpiresAt(),
                true,
                trimmedReason,
                current.version() + 1,
                current.createdAt(),
                now);
        store.update(marked, current.version());
        store.insertTransition(jobId, marked.attempt(), current.state(), current.state(),
                "cancellation requested: " + trimmedReason, now);
        return marked;
    }

    @Override
    @Transactional
    public FactoryJob startNextAttempt(String jobId, String reason) {
        FactoryJob current = lockJob(jobId);
        if (current.state() != JobState.RETRY_PENDING) {
            throw new InvalidJobTransitionException(
                    "Cannot start next attempt for job " + jobId + " in state " + current.state());
        }
        if (current.cancelRequested()) {
            throw new InvalidJobTransitionException(
                    "Job " + jobId + " has cancellation requested and cannot retry");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (current.attempt() >= current.policy().maxAttempts()) {
            String quarantineReason = "Max attempts reached (" + current.attempt() + ")";
            FactoryJob quarantined = new FactoryJob(
                    current.id(),
                    current.requestId(),
                    current.domain(),
                    current.repository(),
                    current.defaultBranch(),
                    current.buildProfile(),
                    current.checks(),
                    current.publisher(),
                    current.baseSha(),
                    current.attempt(),
                    current.policy(),
                    JobState.QUARANTINED,
                    null,
                    null,
                    null,
                    false,
                    null,
                    current.version() + 1,
                    current.createdAt(),
                    now);
            store.update(quarantined, current.version());
            store.insertTransition(jobId, quarantined.attempt(), JobState.RETRY_PENDING, JobState.QUARANTINED,
                    quarantineReason, now);
            return quarantined;
        }

        int nextAttempt = current.attempt() + 1;
        FactoryJob queued = new FactoryJob(
                current.id(),
                current.requestId(),
                current.domain(),
                current.repository(),
                current.defaultBranch(),
                current.buildProfile(),
                current.checks(),
                current.publisher(),
                current.baseSha(),
                nextAttempt,
                current.policy(),
                JobState.QUEUED,
                null,
                null,
                null,
                false,
                null,
                current.version() + 1,
                current.createdAt(),
                now);
        store.update(queued, current.version());
        store.insertTransition(jobId, nextAttempt, JobState.RETRY_PENDING, JobState.QUEUED, reason, now);
        return queued;
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobTransition> transitions(String jobId) {
        return store.findTransitions(jobId);
    }

    private FactoryJob lockJob(String jobId) {
        return store.findByIdForUpdate(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
    }
}
