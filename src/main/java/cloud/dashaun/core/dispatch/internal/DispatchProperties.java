package cloud.dashaun.core.dispatch.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("factory.dispatch")
record DispatchProperties(
        @DefaultValue("3") int defaultMaxAttempts,
        @DefaultValue("30s") Duration leaseDuration,
        @DefaultValue("5s") Duration retryBackoff,
        @DefaultValue("true") boolean fallbackToDirectOnBrokerFailure,
        @DefaultValue BrokerConfig broker) {

    DispatchProperties {
        if (defaultMaxAttempts < 1 || defaultMaxAttempts > 10) {
            defaultMaxAttempts = 3;
        }
        if (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative()) {
            leaseDuration = Duration.ofSeconds(30);
        }
        if (retryBackoff == null || retryBackoff.isNegative()) {
            retryBackoff = Duration.ofSeconds(5);
        }
        if (broker == null) {
            broker = new BrokerConfig(false, true, "/factory", "factory-dispatcher");
        }
    }

    record BrokerConfig(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("true") boolean requireIsolatedVhost,
            @DefaultValue("/factory") String expectedVhost,
            @DefaultValue("factory-dispatcher") String expectedUsername) {
    }
}
