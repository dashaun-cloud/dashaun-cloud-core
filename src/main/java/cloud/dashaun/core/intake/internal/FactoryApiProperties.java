package cloud.dashaun.core.intake.internal;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("factory.api")
record FactoryApiProperties(
        @Nullable List<CallerConfig> callers,
        @DefaultValue("opencode") String defaultRuntimeSpace,
        @DefaultValue("2") int defaultMaxAttempts,
        @DefaultValue("300") int defaultTimeoutSeconds) {

    FactoryApiProperties {
        callers = callers == null ? List.of() : List.copyOf(callers);
        defaultRuntimeSpace = defaultRuntimeSpace == null || defaultRuntimeSpace.isBlank()
                ? "opencode" : defaultRuntimeSpace.trim();
        if (defaultMaxAttempts < 1) {
            defaultMaxAttempts = 2;
        }
        if (defaultTimeoutSeconds < 1) {
            defaultTimeoutSeconds = 300;
        }
    }

    record CallerConfig(
            @Nullable String subject,
            @Nullable String token,
            @Nullable List<String> domains,
            @DefaultValue("false") boolean write) {
    }
}
