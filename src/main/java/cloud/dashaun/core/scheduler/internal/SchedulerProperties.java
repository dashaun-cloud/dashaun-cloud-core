package cloud.dashaun.core.scheduler.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("factory.scheduler")
record SchedulerProperties(
        @DefaultValue("2") int maxGlobalConcurrency,
        @DefaultValue("1") int maxPerRepoConcurrency,
        @DefaultValue("1") int maxGpuUnits,
        @DefaultValue("2") int defaultMaxAttempts,
        @DefaultValue("3") int maxChangesPerRepoPerWindow,
        @DefaultValue("24h") Duration changeWindow,
        @DefaultValue("2") int quarantineFailureThreshold) {

    SchedulerProperties {
        if (maxGlobalConcurrency < 1) {
            maxGlobalConcurrency = 2;
        }
        if (maxPerRepoConcurrency < 1) {
            maxPerRepoConcurrency = 1;
        }
        if (maxGpuUnits < 0) {
            maxGpuUnits = 1;
        }
        if (defaultMaxAttempts < 1) {
            defaultMaxAttempts = 2;
        }
        if (maxChangesPerRepoPerWindow < 1) {
            maxChangesPerRepoPerWindow = 3;
        }
        if (changeWindow == null || changeWindow.isZero() || changeWindow.isNegative()) {
            changeWindow = Duration.ofHours(24);
        }
        if (quarantineFailureThreshold < 1) {
            quarantineFailureThreshold = 2;
        }
    }
}
