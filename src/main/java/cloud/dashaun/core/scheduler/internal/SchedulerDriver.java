package cloud.dashaun.core.scheduler.internal;

import java.time.Clock;

import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "factory.scheduler.driver.enabled", havingValue = "true")
class SchedulerDriver {
    private final ContinuousScheduler scheduler;
    private final FactoryDispatcher dispatcher;
    private final PauseControl pause;
    private final Clock clock;
    private final JdbcClient jdbc;

    SchedulerDriver(ContinuousScheduler scheduler, FactoryDispatcher dispatcher,
            PauseControl pause, Clock clock, JdbcClient jdbc) {
        this.scheduler = scheduler;
        this.dispatcher = dispatcher;
        this.pause = pause;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    // Serialize rolling replicas. Executors must hand off durable work without waiting for a build.
    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    @Transactional
    public void tick() {
        if (!jdbc.sql("select pg_try_advisory_xact_lock(610013)").query(Boolean.class).single()) return;
        var now = clock.instant();
        dispatcher.reclaimExpiredLeases(now);
        if (pause.isPaused(PauseControl.GLOBAL_SCOPE)) return;
        scheduler.scheduleNext(now);
        dispatcher.flushOutbox(1);
    }
}
