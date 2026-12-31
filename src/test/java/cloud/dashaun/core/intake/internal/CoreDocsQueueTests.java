package cloud.dashaun.core.intake.internal;

import cloud.dashaun.core.intake.FactoryCaller;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CoreDocsQueueTests {
    @Test
    void onlyQueuesTheApprovedRevisionWhileActive() throws Exception {
        var auth = mock(CallerAuthenticator.class);
        var scheduler = mock(ContinuousScheduler.class);
        var pause = mock(PauseControl.class);
        var sha = "a".repeat(40);
        var queue = new CoreDocsQueue(auth, scheduler, pause, sha);
        var mvc = MockMvcBuilders.standaloneSetup(queue).build();
        var url = "/api/v1/factory/core-docs";
        var request = post(url).contentType("application/json").content("{\"baseSha\":\"" + sha + "\"}");
        var domains = Set.of(CoreDocsQueue.DOMAIN);
        when(auth.authenticate(any())).thenReturn(new FactoryCaller("reader", domains, false),
                new FactoryCaller("writer", domains, true));
        mvc.perform(request).andExpect(status().isForbidden());
        mvc.perform(post(url).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post(url).contentType("application/json").content("{\"baseSha\":\"" + "b".repeat(40) + "\"}"))
                .andExpect(status().isConflict());
        when(pause.isPaused(CoreDocsQueue.DOMAIN)).thenReturn(true, false);
        mvc.perform(request).andExpect(status().isServiceUnavailable());
        when(scheduler.isRepositoryQuarantined(CoreDocsQueue.REPO)).thenReturn(true, false);
        mvc.perform(request).andExpect(status().isServiceUnavailable());
        verify(scheduler, never()).enqueue(any());
        mvc.perform(request).andExpect(status().isOk());
        verify(scheduler).enqueue(argThat(w -> w.baseSha().equals(sha) && w.domain().equals(CoreDocsQueue.DOMAIN)
                && w.allowedPaths().equals(CoreDocsQueue.PATHS) && w.maxAttempts() == 1));
    }
}
