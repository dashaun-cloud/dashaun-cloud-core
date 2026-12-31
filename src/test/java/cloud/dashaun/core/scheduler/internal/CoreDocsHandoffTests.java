package cloud.dashaun.core.scheduler.internal;
import java.time.*;
import java.util.*;
import cloud.dashaun.core.catalog.*;
import cloud.dashaun.core.dispatch.*;
import cloud.dashaun.core.jobs.*;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.*;
import org.junit.jupiter.api.Test;
import static cloud.dashaun.core.jobs.JobState.*;
import static cloud.dashaun.core.scheduler.ScheduledWorkItem.Status.DISPATCHED;
import static cloud.dashaun.core.scheduler.internal.CoreDocsHandoff.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class CoreDocsHandoffTests {
    static final String SHA = "a".repeat(40), K = "core-docs-" + SHA, E = "factory.workspace.requested.v1";
    static final List<String> O = List.of("README.md");
    static final Instant T = Instant.parse("2026-12-31T19:00:00Z");
    static final ProjectEntry P = new ProjectEntry(DOMAIN, REPO, "main", "java25", List.of("test"), new ProjectEntry.PublisherConfig(ProjectEntry.PublisherType.CF_DEPLOY_VERIFIED, "prod", "deploy.yml"), "v1", true);
    static FactoryJob j(String d, String r, String sp, List<String> p, JobState st, boolean c, String sha) { return new FactoryJob("j1", "sched-" + K, d, r, "main", "java25", List.of("test"), P.publisher(), sha, 1, new JobPolicy("v1", sp, 1, 300, p, 3), st, null, null, null, c, null, 0L, T, T); }
    static ScheduledWorkItem w(String d, String r, String k, List<String> p, ScheduledWorkItem.Status st) { return new ScheduledWorkItem("w1", k, d, r, WorkPriority.SMALL_IMPROVEMENT, SHA, "doc", null, p, 0, java.math.BigDecimal.ZERO, null, false, st, "j1", "o1", 0, 1, null, T, T); }
    static DispatchMessage m(String id, String jid, String evt) { return new DispatchMessage(id, "k", jid, SpecialistRole.PLANNER, evt, "w1", Map.of(), DispatchMessage.DispatchMode.DIRECT, DispatchMessage.Status.IN_FLIGHT, 1, 1, "w", T, T, null, T, T); }
    @Test void handoffValidatesAllowlistAndTransitions() {
        var st = mock(SchedulerStore.class); var jb = mock(FactoryJobs.class); var ps = mock(PauseControl.class);
        var h = new CoreDocsHandoff(st, jb, ps); var okM = m("o1", "j1", E); var okJ = j(DOMAIN, REPO, "codex", PATHS, RECEIVED, false, SHA);
        assertThat(matches(w(DOMAIN, REPO, K, PATHS, DISPATCHED))).isTrue();
        for (var b : List.of(w("dashaun.com", REPO, K, PATHS, DISPATCHED), w(DOMAIN, "o/r", K, PATHS, DISPATCHED), w(DOMAIN, REPO, "x", PATHS, DISPATCHED), w(DOMAIN, REPO, K, O, DISPATCHED))) assertThat(matches(b)).isFalse();
        assertThat(h.supports(okJ, okM)).isTrue();
        for (var b : List.of(j("dashaun.com", REPO, "codex", PATHS, RECEIVED, false, SHA), j(DOMAIN, "o/r", "codex", PATHS, RECEIVED, false, SHA), j(DOMAIN, REPO, "opencode", PATHS, RECEIVED, false, SHA), j(DOMAIN, REPO, "codex", O, RECEIVED, false, SHA))) assertThat(h.supports(b, okM)).isFalse();
        assertThat(h.supports(okJ, m("o1", "j1", "other"))).isFalse();
        when(st.findById("w1")).thenReturn(Optional.of(w(DOMAIN, REPO, K, PATHS, DISPATCHED)));
        h.execute(okJ, okM); verify(jb).transition("j1", QUEUED, "Ready for codex docs worker");
        h.execute(j(DOMAIN, REPO, "codex", PATHS, QUEUED, false, SHA), okM); verifyNoMoreInteractions(jb);
        for (var b : List.of(j(DOMAIN, REPO, "codex", PATHS, RUNNING, false, SHA), j(DOMAIN, REPO, "codex", PATHS, RECEIVED, true, SHA), j(DOMAIN, REPO, "codex", PATHS, RECEIVED, false, "b".repeat(40)))) assertThatThrownBy(() -> h.execute(b, okM)).isInstanceOf(IllegalStateException.class);
        for (var bm : List.of(m("bad", "j1", E), m("o1", "j2", E))) assertThatThrownBy(() -> h.execute(okJ, bm)).isInstanceOf(IllegalStateException.class);
        when(ps.isPaused(DOMAIN)).thenReturn(true, false); assertThatThrownBy(() -> h.execute(okJ, okM)).isInstanceOf(IllegalStateException.class);
        when(st.isQuarantined(REPO)).thenReturn(true, false); assertThatThrownBy(() -> h.execute(okJ, okM)).isInstanceOf(IllegalStateException.class);
        when(st.findById("w1")).thenReturn(Optional.of(w(DOMAIN, REPO, K, PATHS, ScheduledWorkItem.Status.QUEUED)), Optional.empty());
        assertThatThrownBy(() -> h.execute(okJ, okM)).isInstanceOf(IllegalStateException.class); assertThatThrownBy(() -> h.execute(okJ, okM)).isInstanceOf(IllegalStateException.class);
    }
    @Test void schedulerRoutesFromRegisteredHandoff() {
        var allow = w(DOMAIN, REPO, K, PATHS, ScheduledWorkItem.Status.QUEUED); var other = w(DOMAIN, REPO, "x", O, ScheduledWorkItem.Status.QUEUED);
        assertThat(route(Optional.of(new CoreDocsHandoff(mock(), mock(), mock())), allow)).isEqualTo("codex");
        assertThat(route(Optional.of(new CoreDocsHandoff(mock(), mock(), mock())), other)).isEqualTo("opencode");
        assertThat(route(Optional.empty(), allow)).isEqualTo("opencode");
    }
    private String route(Optional<CoreDocsHandoff> h, ScheduledWorkItem w) {
        var cat = mock(ProjectCatalog.class); var jb = mock(FactoryJobs.class); var dp = mock(FactoryDispatcher.class); var st = mock(SchedulerStore.class);
        when(cat.resolve(DOMAIN)).thenReturn(Optional.of(P)); when(cat.requireEnabled(DOMAIN)).thenReturn(P); when(st.findQueuedOrderedForUpdate()).thenReturn(List.of(w)); when(st.findActiveDispatched()).thenReturn(List.of()); when(st.findById("w1")).thenReturn(Optional.of(w));
        when(jb.submit(any())).thenReturn(new SubmitResult(j(DOMAIN, REPO, "codex", w.allowedPaths(), RECEIVED, false, SHA), true)); when(dp.enqueue(any())).thenReturn(new FactoryDispatcher.EnqueueResult(m("o1", "j1", E), true));
        new ContinuousSchedulerService(cat, jb, dp, mock(PauseControl.class), st, new SchedulerProperties(2, 1, 1, 2, 3, Duration.ofHours(24), 2), Clock.fixed(T, ZoneOffset.UTC), h).scheduleNext(T);
        var cap = org.mockito.ArgumentCaptor.forClass(JobSubmission.class); verify(jb).submit(cap.capture()); return cap.getValue().policy().runtimeSpace();
    }
}
