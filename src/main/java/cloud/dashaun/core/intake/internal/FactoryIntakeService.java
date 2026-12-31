package cloud.dashaun.core.intake.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.intake.FactoryCaller;
import cloud.dashaun.core.intake.FactoryIntake;
import cloud.dashaun.core.intake.ForbiddenProjectException;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.jobs.JobSubmission;
import cloud.dashaun.core.jobs.SubmitResult;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.publisher.PublicationRecord;
import cloud.dashaun.core.publisher.PublisherPausedException;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FactoryIntakeService implements FactoryIntake {

    private static final Pattern SECRET_LINE = Pattern.compile(
            "(?i)(authorization\\s*:|bearer\\s+[A-Za-z0-9._-]+|gh[ps]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+|-----BEGIN [A-Z ]*PRIVATE KEY-----|(password|secret|api[_-]?key|token)\\s*[:=]\\s*\\S+)");

    private final ProjectCatalog catalog;
    private final FactoryJobs jobs;
    private final TrustedPrPublisher publisher;
    private final PauseControl pauseControl;
    private final SiteDeliveryCoordinator deliveryCoordinator;
    private final IntakeStore intakeStore;
    private final FactoryApiProperties properties;
    private final Clock clock;

    FactoryIntakeService(
            ProjectCatalog catalog,
            FactoryJobs jobs,
            TrustedPrPublisher publisher,
            PauseControl pauseControl,
            SiteDeliveryCoordinator deliveryCoordinator,
            IntakeStore intakeStore,
            FactoryApiProperties properties,
            Clock clock) {
        this.catalog = catalog;
        this.jobs = jobs;
        this.publisher = publisher;
        this.pauseControl = pauseControl;
        this.deliveryCoordinator = deliveryCoordinator;
        this.intakeStore = intakeStore;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public SubmitResponse submit(FactoryCaller caller, SubmitRequest request) {
        if (!caller.canWrite(request.domain())) {
            throw new ForbiddenProjectException("Caller " + caller.subject() + " cannot write to project " + request.domain());
        }
        ProjectEntry project = catalog.requireEnabled(request.domain());
        Optional<String> pauseReason = pauseControl.pauseReason(project.domain());
        if (pauseReason.isPresent()) {
            throw new PublisherPausedException("Factory intake is paused for " + project.domain() + ": " + pauseReason.get());
        }

        Optional<FactoryJob> byRequestId = jobs.findByRequestId(request.requestId());
        if (byRequestId.isPresent()) {
            FactoryJob existing = byRequestId.get();
            if (!caller.canRead(existing.domain())) {
                throw new ForbiddenProjectException("Caller " + caller.subject() + " cannot access project " + existing.domain());
            }
            return new SubmitResponse(
                    existing.id(),
                    existing.requestId(),
                    existing.domain(),
                    existing.state(),
                    false,
                    true,
                    "Duplicate requestId matched existing job");
        }

        String fingerprint = fingerprint(project.domain(), request.baseSha(), request.instruction());
        for (IntakeStore.IntakeRecord candidate : intakeStore.findByFingerprint(project.domain(), request.baseSha(), fingerprint)) {
            Optional<FactoryJob> existingOpt = jobs.findById(candidate.jobId());
            if (existingOpt.isPresent()) {
                FactoryJob existing = existingOpt.get();
                if (existing.state().isActive() || existing.state() == JobState.VERIFIED) {
                    return new SubmitResponse(
                            existing.id(),
                            existing.requestId(),
                            existing.domain(),
                            existing.state(),
                            false,
                            true,
                            "No-op repeat: already satisfied by job " + existing.id());
                }
            }
        }

        JobPolicy policy = new JobPolicy(
                project.policyVersion(),
                request.runtimeSpace() != null ? request.runtimeSpace() : properties.defaultRuntimeSpace(),
                request.maxAttempts() != null ? request.maxAttempts() : properties.defaultMaxAttempts(),
                request.timeoutSeconds() != null ? request.timeoutSeconds() : properties.defaultTimeoutSeconds(),
                request.allowedPaths() != null ? request.allowedPaths() : List.of(),
                null);

        SubmitResult result = jobs.submit(new JobSubmission(request.requestId(), project.domain(), request.baseSha(), policy));
        FactoryJob job = result.job();
        if (result.created()) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            intakeStore.insertIfAbsent(new IntakeStore.IntakeRecord(
                    job.id(),
                    job.domain(),
                    job.baseSha(),
                    caller.subject(),
                    request.instruction(),
                    fingerprint,
                    false,
                    null,
                    null,
                    List.of(),
                    now,
                    now));
            return new SubmitResponse(job.id(), job.requestId(), job.domain(), job.state(), true, false, null);
        }

        return new SubmitResponse(
                job.id(),
                job.requestId(),
                job.domain(),
                job.state(),
                false,
                true,
                "Duplicate requestId matched existing job");
    }

    @Override
    @Transactional(readOnly = true)
    public JobStatus status(FactoryCaller caller, String jobId) {
        FactoryJob job = requireReadableJob(caller, jobId);
        IntakeStore.IntakeRecord intake = intakeStore.findByJobId(job.id()).orElse(null);
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);
        return new JobStatus(
                job.id(),
                job.requestId(),
                job.domain(),
                job.repository(),
                job.defaultBranch(),
                job.baseSha(),
                job.attempt(),
                job.state(),
                job.cancelRequested(),
                job.cancellationReason(),
                intake != null ? intake.submittedBy() : null,
                intake != null ? intake.instruction() : null,
                intake != null && intake.noOp(),
                intake != null ? intake.noOpReason() : null,
                publication,
                delivery,
                job.createdAt(),
                job.updatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectSummary> projects(FactoryCaller caller) {
        return catalog.list().stream()
                .filter(project -> caller.canRead(project.domain()))
                .map(project -> new ProjectSummary(
                        project.domain(),
                        project.repository(),
                        project.defaultBranch(),
                        project.buildProfile(),
                        project.checks(),
                        project.publisher(),
                        project.policyVersion(),
                        project.enabled(),
                        caller.canWrite(project.domain())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public JobDiff diff(FactoryCaller caller, String jobId) {
        FactoryJob job = requireReadableJob(caller, jobId);
        IntakeStore.IntakeRecord intake = intakeStore.findByJobId(job.id()).orElse(null);
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        String unifiedDiff = intake != null ? intake.unifiedDiff() : null;
        boolean emptyDiff = unifiedDiff == null || unifiedDiff.isBlank();
        return new JobDiff(
                job.id(),
                job.domain(),
                job.repository(),
                job.baseSha(),
                publication != null ? publication.commitSha() : null,
                publication != null ? publication.prNumber() : null,
                publication != null ? publication.prUrl() : null,
                intake != null ? intake.modifiedPaths() : List.of(),
                unifiedDiff,
                emptyDiff,
                intake != null && intake.noOp(),
                intake != null ? intake.noOpReason() : null);
    }

    @Override
    @Transactional(readOnly = true)
    public JobEvidence evidence(FactoryCaller caller, String jobId) {
        FactoryJob job = requireReadableJob(caller, jobId);
        IntakeStore.IntakeRecord intake = intakeStore.findByJobId(job.id()).orElse(null);
        PublicationRecord publication = publisher.findByJobId(job.id()).orElse(null);
        DeliveryRecord delivery = deliveryCoordinator.findByJobId(job.id()).orElse(null);
        List<CheckResult> checks = List.of();
        if (delivery != null) {
            checks = deliveryCoordinator.checksForRevision(
                    job.id(), delivery.verifiedBaseSha(), delivery.verifiedHeadSha());
        } else if (publication != null && publication.commitSha() != null) {
            checks = deliveryCoordinator.checksForRevision(
                    job.id(), publication.baseSha(), publication.commitSha());
        }
        return new JobEvidence(
                job.id(),
                job.requestId(),
                job.domain(),
                job.repository(),
                job.baseSha(),
                job.state(),
                intake != null ? intake.submittedBy() : null,
                intake != null && intake.noOp(),
                intake != null ? intake.noOpReason() : null,
                publication,
                delivery,
                checks,
                jobs.transitions(job.id()));
    }

    @Override
    @Transactional
    public CancelResult cancel(FactoryCaller caller, String jobId, String reason) {
        FactoryJob job = requireWritableJob(caller, jobId);
        FactoryJob updated = jobs.requestCancellation(job.id(), reason);
        return new CancelResult(
                updated.id(),
                updated.domain(),
                updated.state(),
                updated.cancelRequested(),
                updated.cancellationReason(),
                updated.updatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public List<HistoryItem> history(FactoryCaller caller, @Nullable String domain, int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        List<FactoryJob> candidates;
        if (domain != null && !domain.isBlank()) {
            String normalized = ProjectEntry.normalizeDomain(domain);
            if (!caller.canRead(normalized)) {
                throw new ForbiddenProjectException("Caller " + caller.subject() + " cannot read project " + normalized);
            }
            candidates = jobs.findRecent(normalized, limit);
        } else {
            int fetchLimit = Math.min(200, Math.max(limit * 4, 100));
            candidates = jobs.findRecent(null, fetchLimit).stream()
                    .filter(job -> caller.canRead(job.domain()))
                    .limit(limit)
                    .toList();
        }
        return candidates.stream()
                .map(job -> {
                    IntakeStore.IntakeRecord intake = intakeStore.findByJobId(job.id()).orElse(null);
                    PublicationRecord pub = publisher.findByJobId(job.id()).orElse(null);
                    DeliveryRecord del = deliveryCoordinator.findByJobId(job.id()).orElse(null);
                    return new HistoryItem(
                            job.id(),
                            job.requestId(),
                            job.domain(),
                            job.repository(),
                            job.baseSha(),
                            job.state(),
                            intake != null ? intake.submittedBy() : null,
                            intake != null ? intake.instruction() : null,
                            intake != null && intake.noOp(),
                            pub != null ? pub.prNumber() : null,
                            pub != null ? pub.prUrl() : null,
                            del != null ? del.state() : null,
                            job.createdAt(),
                            job.updatedAt());
                })
                .toList();
    }

    @Override
    @Transactional
    public void recordDiff(String jobId, String unifiedDiff, List<String> modifiedPaths) {
        FactoryJob job = jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String sanitized = sanitizeDiff(unifiedDiff == null ? "" : unifiedDiff);
        List<String> cleanedPaths = modifiedPaths == null ? List.of() : modifiedPaths.stream()
                .filter(p -> p != null && !p.isBlank())
                .map(String::trim)
                .toList();
        intakeStore.upsertDiff(
                job.id(),
                job.domain(),
                job.baseSha(),
                fingerprint(job.domain(), job.baseSha(), "recorded-diff:" + job.id()),
                sanitized,
                cleanedPaths,
                now);
    }

    @Override
    @Transactional
    public void recordNoOp(String jobId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("No-op reason must not be blank");
        }
        FactoryJob job = jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        intakeStore.upsertNoOp(
                job.id(),
                job.domain(),
                job.baseSha(),
                fingerprint(job.domain(), job.baseSha(), "no-op:" + job.id()),
                reason.trim(),
                now);
    }

    private FactoryJob requireReadableJob(FactoryCaller caller, String jobId) {
        FactoryJob job = jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        if (!caller.canRead(job.domain())) {
            throw new ForbiddenProjectException("Caller " + caller.subject() + " cannot read project " + job.domain());
        }
        return job;
    }

    private FactoryJob requireWritableJob(FactoryCaller caller, String jobId) {
        FactoryJob job = jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        if (!caller.canWrite(job.domain())) {
            throw new ForbiddenProjectException("Caller " + caller.subject() + " cannot write to project " + job.domain());
        }
        return job;
    }

    static String sanitizeDiff(String diff) {
        if (diff.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder(diff.length());
        String[] lines = diff.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (SECRET_LINE.matcher(line).find()) {
                out.append("[REDACTED]");
            } else {
                out.append(line);
            }
            if (i + 1 < lines.length) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    static String fingerprint(String domain, String baseSha, String instruction) {
        String normalizedInstruction = instruction.trim().replaceAll("\\s+", " ");
        String payload = domain + "\n" + baseSha + "\n" + normalizedInstruction;
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
