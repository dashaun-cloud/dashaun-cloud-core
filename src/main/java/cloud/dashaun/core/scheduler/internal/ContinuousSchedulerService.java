package cloud.dashaun.core.scheduler.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.dispatch.FactoryDispatcher.DispatchRequest;
import cloud.dashaun.core.dispatch.SpecialistRole;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobSubmission;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import cloud.dashaun.core.scheduler.ScheduledWorkItem;
import cloud.dashaun.core.scheduler.ScheduledWorkItem.Status;
import cloud.dashaun.core.scheduler.WorkPriority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ContinuousSchedulerService implements ContinuousScheduler {

    private final ProjectCatalog catalog;
    private final FactoryJobs jobs;
    private final FactoryDispatcher dispatcher;
    private final PauseControl pauseControl;
    private final SchedulerStore store;
    private final SchedulerProperties properties;
    private final Clock clock;
    private final Optional<CoreDocsHandoff> docsHandoff;

    ContinuousSchedulerService(
            ProjectCatalog catalog,
            FactoryJobs jobs,
            FactoryDispatcher dispatcher,
            PauseControl pauseControl,
            SchedulerStore store,
            SchedulerProperties properties,
            Clock clock, Optional<CoreDocsHandoff> docsHandoff) {
        this.catalog = catalog;
        this.jobs = jobs;
        this.dispatcher = dispatcher;
        this.pauseControl = pauseControl;
        this.store = store;
        this.properties = properties;
        this.clock = clock;
        this.docsHandoff = docsHandoff;
    }

    @Override
    @Transactional
    public EnqueueWorkResult enqueue(WorkRequest request) {
        Optional<ScheduledWorkItem> existing = store.findByDedupeKey(request.dedupeKey());
        if (existing.isPresent()) {
            return new EnqueueWorkResult(existing.get(), false);
        }
        ProjectEntry project = catalog.requireEnabled(request.domain());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int maxAttempts = request.maxAttempts() != null ? request.maxAttempts() : properties.defaultMaxAttempts();
        ScheduledWorkItem candidate = new ScheduledWorkItem(
                UUID.randomUUID().toString(),
                request.dedupeKey(),
                project.domain(),
                project.repository(),
                request.priority(),
                request.baseSha(),
                request.instruction(),
                request.cveId(),
                request.allowedPaths(),
                request.gpuUnits(),
                request.estimatedCostUsd(),
                null,
                false,
                Status.QUEUED,
                null,
                null,
                0,
                maxAttempts,
                null,
                now,
                now);
        if (store.insertIfAbsent(candidate)) {
            return new EnqueueWorkResult(candidate, true);
        }
        return new EnqueueWorkResult(store.findByDedupeKey(request.dedupeKey()).orElseThrow(), false);
    }

    @Override
    @Transactional
    public ScheduleCycleResult scheduleNext(Instant now) {
        Instant truncatedNow = now.truncatedTo(ChronoUnit.MICROS);
        List<ScheduledWorkItem> queued = store.findQueuedOrderedForUpdate();
        if (queued.isEmpty()) {
            return new ScheduleCycleResult(List.of(), 0, 0, true);
        }
        if (pauseControl.isPaused(PauseControl.GLOBAL_SCOPE)) {
            return new ScheduleCycleResult(List.of(), 0, queued.size(), true);
        }

        List<ScheduledWorkItem> active = store.findActiveDispatched();
        int activeGlobal = active.size();
        int activeGpu = active.stream().mapToInt(ScheduledWorkItem::gpuUnits).sum();
        Map<String, Integer> activeByRepo = new HashMap<>();
        for (ScheduledWorkItem item : active) {
            activeByRepo.merge(item.repository(), 1, Integer::sum);
        }

        Instant windowStart = truncatedNow.minus(properties.changeWindow());
        List<ScheduledWorkItem> dispatched = new ArrayList<>();
        int skippedBounds = 0;
        int skippedPausedOrQuarantined = 0;

        for (ScheduledWorkItem item : queued) {
            if (pauseControl.isPaused(item.domain()) || store.isQuarantined(item.repository())) {
                skippedPausedOrQuarantined++;
                continue;
            }
            if (catalog.resolve(item.domain()).filter(ProjectEntry::enabled).isEmpty()) {
                skippedPausedOrQuarantined++;
                continue;
            }

            int repoActive = activeByRepo.getOrDefault(item.repository(), 0);
            long recentChanges = store.countAcceptedInWindow(item.repository(), windowStart);
            boolean withinGlobal = activeGlobal < properties.maxGlobalConcurrency();
            boolean withinRepo = repoActive < properties.maxPerRepoConcurrency();
            boolean withinGpu = activeGpu + item.gpuUnits() <= properties.maxGpuUnits();
            boolean withinChangeBudget = recentChanges < properties.maxChangesPerRepoPerWindow();

            if (!withinGlobal || !withinRepo || !withinGpu || !withinChangeBudget) {
                skippedBounds++;
                continue;
            }

            ProjectEntry project = catalog.requireEnabled(item.domain());
            JobPolicy policy = new JobPolicy(
                    project.policyVersion(), docsHandoff.isPresent() && CoreDocsHandoff.matches(item) ? "codex" : "opencode", item.maxAttempts(), 300, item.allowedPaths(), 3);
            FactoryJob job = jobs.submit(new JobSubmission(
                    "sched-" + item.dedupeKey(), project.domain(), item.baseSha(), policy)).job();
            String dispatchKey = "sched-dispatch:" + item.id() + ":attempt:" + (item.attempts() + 1);
            Map<String, Object> payload = item.cveId() == null
                    ? Map.of("workId", item.id(), "priority", item.priority().name(), "instruction", item.instruction())
                    : Map.of("workId", item.id(), "priority", item.priority().name(),
                            "cveId", item.cveId(), "instruction", item.instruction());
            var outbox = dispatcher.enqueue(new DispatchRequest(
                    dispatchKey,
                    job.id(),
                    specialistFor(item.priority()),
                    "factory.workspace.requested.v1",
                    item.id(),
                    payload,
                    item.maxAttempts())).message();

            store.markDispatched(item.id(), job.id(), outbox.id(), truncatedNow);
            dispatched.add(store.findById(item.id()).orElseThrow());

            activeGlobal++;
            activeGpu += item.gpuUnits();
            activeByRepo.merge(item.repository(), 1, Integer::sum);
        }

        return new ScheduleCycleResult(List.copyOf(dispatched), skippedBounds, skippedPausedOrQuarantined, dispatched.isEmpty());
    }

    @Override
    @Transactional
    public ScheduledWorkItem recordAccepted(String workId, BigDecimal actualCostUsd, boolean humanIntervened) {
        validateCost(actualCostUsd);
        ScheduledWorkItem item = lockItem(workId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        store.updateOutcome(item.id(), Status.VERIFIED, item.attempts() + 1, actualCostUsd, humanIntervened, null, now);
        store.resetRepoFailures(item.repository(), now);
        return store.findById(item.id()).orElseThrow();
    }

    @Override
    @Transactional
    public ScheduledWorkItem recordRolledBack(
            String workId, BigDecimal actualCostUsd, boolean humanIntervened, String reason) {
        validateCost(actualCostUsd);
        ScheduledWorkItem item = lockItem(workId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        store.updateOutcome(item.id(), Status.ROLLED_BACK, item.attempts() + 1, actualCostUsd, humanIntervened, reason, now);
        store.recordRepoFailure(item.repository(), properties.quarantineFailureThreshold(), reason, now);
        return store.findById(item.id()).orElseThrow();
    }

    @Override
    @Transactional
    public ScheduledWorkItem recordFailure(
            String workId, BigDecimal actualCostUsd, boolean humanIntervened, String reason) {
        validateCost(actualCostUsd);
        ScheduledWorkItem item = lockItem(workId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int nextAttempts = item.attempts() + 1;
        if (nextAttempts >= item.maxAttempts()) {
            store.updateOutcome(item.id(), Status.QUARANTINED, nextAttempts, actualCostUsd, humanIntervened, reason, now);
            store.recordRepoFailure(item.repository(), properties.quarantineFailureThreshold(), reason, now);
        } else {
            store.updateOutcome(item.id(), Status.QUEUED, nextAttempts, actualCostUsd, humanIntervened, reason, now);
        }
        return store.findById(item.id()).orElseThrow();
    }

    @Override
    @Transactional
    public void releaseQuarantine(String repository) {
        store.resetRepoFailures(repository.trim(), clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isRepositoryQuarantined(String repository) {
        return store.isQuarantined(repository.trim());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ScheduledWorkItem> findById(String workId) {
        return store.findById(workId);
    }

    @Override
    @Transactional(readOnly = true)
    public SchedulerMetrics metrics() {
        List<ScheduledWorkItem> all = store.findAll();
        long accepted = all.stream().filter(i -> i.status() == Status.VERIFIED).count();
        long rolledBack = all.stream().filter(i -> i.status() == Status.ROLLED_BACK).count();
        long quarantined = all.stream().filter(i -> i.status() == Status.QUARANTINED).count();
        long terminal = accepted + rolledBack + quarantined;
        long interventions = all.stream()
                .filter(i -> i.status() == Status.VERIFIED || i.status() == Status.ROLLED_BACK || i.status() == Status.QUARANTINED)
                .filter(ScheduledWorkItem::humanIntervened)
                .count();
        BigDecimal totalCost = all.stream()
                .map(i -> i.actualCostUsd() != null ? i.actualCostUsd() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.HALF_UP);
        BigDecimal costPerAccepted = accepted == 0
                ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
                : totalCost.divide(BigDecimal.valueOf(accepted), 4, RoundingMode.HALF_UP);
        double interventionRate = terminal == 0 ? 0.0 : (double) interventions / (double) terminal;
        return new SchedulerMetrics(accepted, rolledBack, quarantined, interventions, totalCost, costPerAccepted, interventionRate);
    }

    private ScheduledWorkItem lockItem(String workId) {
        return store.findByIdForUpdate(workId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown scheduled work item: " + workId));
    }

    private static SpecialistRole specialistFor(WorkPriority priority) {
        return switch (priority) {
            case INCIDENT, SECURITY_PATCH, EXPLICIT_REQUEST -> SpecialistRole.CODER;
            case SMALL_IMPROVEMENT -> SpecialistRole.PLANNER;
        };
    }

    private static void validateCost(BigDecimal cost) {
        if (cost == null || cost.signum() < 0) {
            throw new IllegalArgumentException("actualCostUsd must be non-negative");
        }
    }
}
