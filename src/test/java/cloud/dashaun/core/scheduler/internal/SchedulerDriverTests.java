package cloud.dashaun.core.scheduler.internal;

import java.time.Clock;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest
@Import(PostgresTestConfiguration.class)
@Transactional
class SchedulerDriverTests {
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.context.ApplicationContext context;

    @Test
    void disabledByDefault() {
        assertThat(context.getBeansOfType(SchedulerDriver.class)).isEmpty();
    }

    @Test
    void recoversDuringPauseAndResumesWithOneBoundedFlush() {
        var scheduler = mock(ContinuousScheduler.class);
        var dispatcher = mock(FactoryDispatcher.class);
        var pause = mock(PauseControl.class);
        var clock = Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC);
        var driver = new SchedulerDriver(scheduler, dispatcher, pause, clock, jdbc);
        when(pause.isPaused(PauseControl.GLOBAL_SCOPE)).thenReturn(true, false);
        driver.tick();
        verify(dispatcher).reclaimExpiredLeases(clock.instant());
        verifyNoMoreInteractions(dispatcher, scheduler);
        driver.tick();
        verify(dispatcher, times(2)).reclaimExpiredLeases(clock.instant());
        verify(scheduler).scheduleNext(clock.instant());
        verify(dispatcher).flushOutbox(1);
        verifyNoMoreInteractions(dispatcher, scheduler);
    }
}
