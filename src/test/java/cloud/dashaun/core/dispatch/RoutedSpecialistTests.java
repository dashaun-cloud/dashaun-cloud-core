package cloud.dashaun.core.dispatch;

import cloud.dashaun.core.jobs.FactoryJob;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RoutedSpecialistTests {
    @Test
    void preservesExistingExecutorAndRejectsAmbiguousMatches() {
        var job = mock(FactoryJob.class);
        var message = mock(DispatchMessage.class);
        var fallback = mock(SpecialistExecutor.class);
        var docs = mock(RoutedSpecialist.class);
        RoutedSpecialist.dispatch(List.of(docs), fallback, job, message, 2);
        verify(fallback).execute(message, 2);
        verify(docs, never()).execute(any(), any());
        when(docs.supports(job, message)).thenReturn(true);
        RoutedSpecialist.dispatch(List.of(docs), fallback, job, message, 3);
        verify(docs).execute(job, message);
        assertThatThrownBy(() -> RoutedSpecialist.dispatch(List.of(docs, docs), fallback, job, message, 4))
                .isInstanceOf(IllegalStateException.class);
        verifyNoMoreInteractions(fallback);
        verify(docs, times(1)).execute(job, message);
    }
}
