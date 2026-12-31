package cloud.dashaun.core.intake.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.dispatch.SpecialistExecutor;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import cloud.dashaun.core.scheduler.WorkPriority;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Primary
@ConditionalOnProperty(name = "factory.core-docs.enabled", havingValue = "true")
@RequestMapping("/api/v1/factory/core-docs")
class CoreDocsQueue implements SpecialistExecutor {
    static final String DOMAIN = "core.dashaun.cloud";
    static final String REPO = "dashaun-cloud/dashaun-cloud-core";
    static final List<String> PATHS = List.of("docs/software-factory/experiments/013-continuous-bounded-scheduler.md");
    private final CallerAuthenticator auth;
    private final ContinuousScheduler scheduler;
    private final FactoryDispatcher dispatcher;
    private final FactoryJobs jobs;
    private final PauseControl pause;
    private final Clock clock;

    CoreDocsQueue(CallerAuthenticator auth, @org.springframework.context.annotation.Lazy ContinuousScheduler scheduler,
            @org.springframework.context.annotation.Lazy FactoryDispatcher dispatcher,
            FactoryJobs jobs, PauseControl pause, Clock clock) {
        this.auth = auth;
        this.scheduler = scheduler;
        this.dispatcher = dispatcher;
        this.jobs = jobs;
        this.pause = pause;
        this.clock = clock;
    }

    record Request(String baseSha) {}

    @PostMapping
    ContinuousScheduler.EnqueueWorkResult submit(HttpServletRequest http, @RequestBody Request request) {
        if (!auth.authenticate(http).canWrite(DOMAIN)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (stopped()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (request.baseSha() == null || !request.baseSha().matches("[a-f0-9]{40}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return scheduler.enqueue(new ContinuousScheduler.WorkRequest("core-docs-" + request.baseSha(),
                DOMAIN, WorkPriority.SMALL_IMPROVEMENT, request.baseSha(),
                "Explain how to distinguish the scheduler fixture from a live delivery.", null,
                PATHS, 0, BigDecimal.ZERO, 1));
    }

    boolean stopped() {
        return pause.isPaused(DOMAIN) || scheduler.isRepositoryQuarantined(REPO);
    }

    @Scheduled(fixedDelayString = "30000")
    void tick() {
        if (stopped()) return;
        dispatcher.reclaimExpiredLeases(clock.instant());
        scheduler.scheduleNext(clock.instant());
        if (!stopped()) dispatcher.flushOutbox(1);
    }

    @Override
    public void execute(DispatchMessage message, int attempt) {
        var work = scheduler.findById(message.correlationId()).orElseThrow();
        var job = jobs.findById(message.jobId()).orElseThrow();
        if (stopped() || !message.id().equals(work.dispatchOutboxId()) || !job.id().equals(work.jobId())
                || !DOMAIN.equals(job.domain()) || !REPO.equals(job.repository()) || job.cancelRequested()
                || !job.requestId().equals("sched-core-docs-" + job.baseSha())
                || !PATHS.equals(job.policy().allowedPaths()) || !job.baseSha().equals(work.baseSha()))
            throw new IllegalStateException("Invalid Core documentation handoff");
        if (job.state() == JobState.RECEIVED)
            jobs.transition(job.id(), JobState.QUEUED, "Ready for the isolated documentation worker");
    }
}
