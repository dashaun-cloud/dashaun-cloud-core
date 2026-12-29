package cloud.dashaun.core.delivery.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryGateway;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.DeliveryRecord.SmokeStatus;
import cloud.dashaun.core.delivery.DeliveryRecord.State;
import cloud.dashaun.core.delivery.DeliveryStrategy;
import cloud.dashaun.core.delivery.MergeSerializationException;
import cloud.dashaun.core.delivery.PrRevision;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.delivery.SmokeCheckResult;
import cloud.dashaun.core.delivery.StaleVerificationException;
import cloud.dashaun.core.delivery.UnsupportedDeliveryStrategyException;
import cloud.dashaun.core.delivery.WorkflowRunStatus;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.publisher.PublisherPausedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SiteDeliveryService implements SiteDeliveryCoordinator {

    private final FactoryJobs jobs;
    private final ProjectCatalog catalog;
    private final PauseControl pauseControl;
    private final List<DeliveryStrategy> strategies;
    private final DeliveryGateway gateway;
    private final DeliveryStore store;
    private final Clock clock;

    SiteDeliveryService(
            FactoryJobs jobs,
            ProjectCatalog catalog,
            PauseControl pauseControl,
            List<DeliveryStrategy> strategies,
            DeliveryGateway gateway,
            DeliveryStore store,
            Clock clock) {
        this.jobs = jobs;
        this.catalog = catalog;
        this.pauseControl = pauseControl;
        this.strategies = List.copyOf(strategies);
        this.gateway = gateway;
        this.store = store;
        this.clock = clock;
    }

    @Override
    @Transactional
    public CheckResult recordCheck(CheckResult check) {
        FactoryJob job = requireJob(check.jobId());
        if (!job.repository().equals(check.repository())) {
            throw new IllegalArgumentException(
                    "Check repository " + check.repository() + " does not match job repository " + job.repository());
        }
        CheckResult normalized = new CheckResult(
                check.jobId(),
                check.repository(),
                check.prNumber(),
                check.baseSha(),
                check.headSha(),
                check.checkName(),
                check.passed(),
                check.summary(),
                check.checkedAt().truncatedTo(ChronoUnit.MICROS));
        store.upsertCheck(normalized);
        return normalized;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CheckResult> checksForRevision(String jobId, String baseSha, String headSha) {
        return store.findChecksForRevision(jobId, baseSha, headSha);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasFreshRequiredChecks(String jobId, PrRevision liveRevision) {
        FactoryJob job = requireJob(jobId);
        ProjectEntry project = catalog.requireEnabled(job.domain());
        DeliveryStrategy strategy = selectStrategy(project);
        List<String> required = strategy.requiredChecks(project);
        Map<String, Boolean> byName = store.findChecksForRevision(jobId, liveRevision.baseSha(), liveRevision.headSha())
                .stream()
                .collect(Collectors.toMap(CheckResult::checkName, CheckResult::passed, (a, b) -> b));
        return required.stream().allMatch(name -> Boolean.TRUE.equals(byName.get(name)));
    }

    @Override
    @Transactional
    public DeliveryRecord mergeWhenVerified(String jobId, int prNumber, String previousHealthySha, Duration lockTtl) {
        if (lockTtl == null || lockTtl.isZero() || lockTtl.isNegative()) {
            throw new IllegalArgumentException("lockTtl must be positive");
        }
        FactoryJob job = requireJob(jobId);
        Optional<String> pauseReason = pauseControl.pauseReason(job.domain());
        if (pauseReason.isPresent()) {
            throw new PublisherPausedException("Delivery is paused for " + job.domain() + ": " + pauseReason.get());
        }

        ProjectEntry project = catalog.requireEnabled(job.domain());
        DeliveryStrategy strategy = selectStrategy(project);

        PrRevision live = gateway.fetchPrRevision(job.repository(), prNumber);
        if (!live.open()) {
            throw new StaleVerificationException("PR #" + prNumber + " is no longer open");
        }
        if (!hasFreshRequiredChecks(jobId, live)) {
            throw new StaleVerificationException(
                    "Checks are missing, failed, or stale for base=" + live.baseSha() + " head=" + live.headSha()
                            + "; retest required after branch movement");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!store.acquireMergeLock(job.repository(), jobId, now, now.plus(lockTtl))) {
            throw new MergeSerializationException(
                    "Another delivery currently holds the merge lock for " + job.repository());
        }

        String mergeSha = gateway.mergePr(job.repository(), prNumber, live.headSha());
        DeliveryRecord record = new DeliveryRecord(
                jobId,
                job.repository(),
                prNumber,
                live.baseSha(),
                live.headSha(),
                mergeSha,
                previousHealthySha,
                strategy.workflowName(project),
                null,
                null,
                null,
                SmokeStatus.PENDING,
                null,
                null,
                null,
                State.MERGED,
                now,
                now);
        store.upsertDelivery(record);
        return record;
    }

    @Override
    @Transactional
    public DeliveryRecord observeDeploymentAndSmoke(String jobId) {
        FactoryJob job = requireJob(jobId);
        DeliveryRecord current = store.findByJobId(jobId)
                .orElseThrow(() -> new IllegalStateException("No delivery record found for job " + jobId));
        if (current.mergeCommitSha() == null) {
            throw new IllegalStateException("Delivery for job " + jobId + " has no mergeCommitSha");
        }

        Optional<WorkflowRunStatus> runOpt = gateway.findWorkflowRun(
                current.repository(), current.workflowName(), current.mergeCommitSha());
        if (runOpt.isEmpty()) {
            return current;
        }
        WorkflowRunStatus run = runOpt.get();
        if (!current.mergeCommitSha().equals(run.headSha())) {
            throw new StaleVerificationException(
                    "Workflow run " + run.runId() + " headSha " + run.headSha()
                            + " does not match merged revision " + current.mergeCommitSha());
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!run.isCompletedSuccess() && !run.isCompletedFailure()) {
            DeliveryRecord deploying = new DeliveryRecord(
                    current.jobId(), current.repository(), current.prNumber(),
                    current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                    current.previousHealthySha(), current.workflowName(),
                    run.runId(), run.htmlUrl(), run.conclusion(),
                    SmokeStatus.PENDING, null, current.recoveryCommitSha(), current.recoveryRunId(),
                    State.DEPLOYING, current.createdAt(), now);
            store.upsertDelivery(deploying);
            return deploying;
        }

        if (run.isCompletedFailure()) {
            DeliveryRecord failed = new DeliveryRecord(
                    current.jobId(), current.repository(), current.prNumber(),
                    current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                    current.previousHealthySha(), current.workflowName(),
                    run.runId(), run.htmlUrl(), run.conclusion(),
                    SmokeStatus.FAILED, "Existing delivery workflow concluded with " + run.conclusion(),
                    current.recoveryCommitSha(), current.recoveryRunId(),
                    State.SMOKE_FAILED, current.createdAt(), now);
            store.upsertDelivery(failed);
            return failed;
        }

        SmokeCheckResult smoke = gateway.runSmokeCheck(job.domain(), current);
        if (smoke.passed()) {
            DeliveryRecord verified = new DeliveryRecord(
                    current.jobId(), current.repository(), current.prNumber(),
                    current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                    current.previousHealthySha(), current.workflowName(),
                    run.runId(), run.htmlUrl(), run.conclusion(),
                    SmokeStatus.PASSED, smoke.summary(),
                    current.recoveryCommitSha(), current.recoveryRunId(),
                    State.VERIFIED, current.createdAt(), now);
            store.upsertDelivery(verified);
            store.releaseMergeLock(current.repository(), jobId);
            return verified;
        }

        DeliveryRecord smokeFailed = new DeliveryRecord(
                current.jobId(), current.repository(), current.prNumber(),
                current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                current.previousHealthySha(), current.workflowName(),
                run.runId(), run.htmlUrl(), run.conclusion(),
                SmokeStatus.FAILED, smoke.summary(),
                current.recoveryCommitSha(), current.recoveryRunId(),
                State.SMOKE_FAILED, current.createdAt(), now);
        store.upsertDelivery(smokeFailed);
        return smokeFailed;
    }

    @Override
    @Transactional
    public DeliveryRecord recoverThroughExistingDelivery(String jobId, String reason) {
        FactoryJob job = requireJob(jobId);
        DeliveryRecord current = store.findByJobId(jobId)
                .orElseThrow(() -> new IllegalStateException("No delivery record found for job " + jobId));
        if (current.state() != State.SMOKE_FAILED && current.state() != State.RECOVERING) {
            throw new IllegalStateException(
                    "Cannot recover delivery in state " + current.state() + " for job " + jobId);
        }
        if (current.mergeCommitSha() == null) {
            throw new IllegalStateException("Missing mergeCommitSha for recovery");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String recoverySha = current.recoveryCommitSha() != null
                ? current.recoveryCommitSha()
                : gateway.revertMergedRevision(current.repository(), job.defaultBranch(), current.mergeCommitSha(), reason);

        Optional<WorkflowRunStatus> recoveryRunOpt = gateway.findWorkflowRun(
                current.repository(), current.workflowName(), recoverySha);
        if (recoveryRunOpt.isEmpty() || !recoveryRunOpt.get().isCompletedSuccess()) {
            DeliveryRecord recovering = new DeliveryRecord(
                    current.jobId(), current.repository(), current.prNumber(),
                    current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                    current.previousHealthySha(), current.workflowName(),
                    current.workflowRunId(), current.workflowRunUrl(), current.workflowConclusion(),
                    current.smokeStatus(), current.smokeSummary(),
                    recoverySha, recoveryRunOpt.map(WorkflowRunStatus::runId).orElse(null),
                    State.RECOVERING, current.createdAt(), now);
            store.upsertDelivery(recovering);
            return recovering;
        }

        WorkflowRunStatus recRun = recoveryRunOpt.get();
        if (!recoverySha.equals(recRun.headSha())) {
            throw new StaleVerificationException("Recovery workflow run SHA mismatch");
        }
        SmokeCheckResult smoke = gateway.runSmokeCheck(job.domain(), current);
        if (!smoke.passed()) {
            DeliveryRecord stillRecovering = new DeliveryRecord(
                    current.jobId(), current.repository(), current.prNumber(),
                    current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                    current.previousHealthySha(), current.workflowName(),
                    current.workflowRunId(), current.workflowRunUrl(), current.workflowConclusion(),
                    SmokeStatus.FAILED, "Recovery smoke check failed: " + smoke.summary(),
                    recoverySha, recRun.runId(),
                    State.RECOVERING, current.createdAt(), now);
            store.upsertDelivery(stillRecovering);
            return stillRecovering;
        }

        DeliveryRecord rolledBack = new DeliveryRecord(
                current.jobId(), current.repository(), current.prNumber(),
                current.verifiedBaseSha(), current.verifiedHeadSha(), current.mergeCommitSha(),
                current.previousHealthySha(), current.workflowName(),
                current.workflowRunId(), current.workflowRunUrl(), current.workflowConclusion(),
                SmokeStatus.PASSED, "Restored previous healthy site: " + smoke.summary(),
                recoverySha, recRun.runId(),
                State.ROLLED_BACK, current.createdAt(), now);
        store.upsertDelivery(rolledBack);
        store.releaseMergeLock(current.repository(), jobId);
        return rolledBack;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DeliveryRecord> findByJobId(String jobId) {
        return store.findByJobId(jobId);
    }

    private FactoryJob requireJob(String jobId) {
        return jobs.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
    }

    private DeliveryStrategy selectStrategy(ProjectEntry project) {
        return strategies.stream()
                .filter(s -> s.supports(project.publisher().type()))
                .findFirst()
                .orElseThrow(() -> new UnsupportedDeliveryStrategyException(
                        "No site delivery strategy supports publisher type " + project.publisher().type()
                                + " (managed Spring releases remain owned by Advisor Promote)"));
    }
}
