package cloud.dashaun.core.scheduler.internal;
import java.util.List;
import cloud.dashaun.core.dispatch.*;
import cloud.dashaun.core.jobs.*;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ScheduledWorkItem;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "factory.core-docs.enabled", havingValue = "true")
record CoreDocsHandoff(SchedulerStore store, FactoryJobs jobs, PauseControl pause) implements RoutedSpecialist {
    static final String DOMAIN = "core.dashaun.cloud", REPO = "dashaun-cloud/dashaun-cloud-core";
    static final List<String> PATHS = List.of("docs/software-factory/experiments/013-continuous-bounded-scheduler.md");
    static boolean matches(ScheduledWorkItem item) {
        return DOMAIN.equals(item.domain()) && REPO.equals(item.repository()) && PATHS.equals(item.allowedPaths())
                && ("core-docs-" + item.baseSha()).equals(item.dedupeKey());
    }
    public boolean supports(FactoryJob job, DispatchMessage message) {
        return DOMAIN.equals(job.domain()) && REPO.equals(job.repository())
                && PATHS.equals(job.policy().allowedPaths()) && "codex".equals(job.policy().runtimeSpace())
                && "factory.workspace.requested.v1".equals(message.eventType());
    }
    public void execute(FactoryJob job, DispatchMessage message) {
        var item = store.findById(message.correlationId()).orElseThrow(CoreDocsHandoff::invalid);
        if (!matches(item) || !supports(job, message) || pause.isPaused(DOMAIN) || store.isQuarantined(REPO)
                || !job.id().equals(message.jobId()) || !job.id().equals(item.jobId())
                || !message.id().equals(item.dispatchOutboxId()) || job.cancelRequested()
                || !job.baseSha().equals(item.baseSha()) || !job.requestId().equals("sched-" + item.dedupeKey())
                || item.status() != ScheduledWorkItem.Status.DISPATCHED) throw invalid();
        if (job.state() == JobState.RECEIVED) jobs.transition(job.id(), JobState.QUEUED, "Ready for codex docs worker");
        else if (job.state() != JobState.QUEUED) throw invalid();
    }
    private static IllegalStateException invalid() { return new IllegalStateException("Invalid documentation handoff"); }
}
