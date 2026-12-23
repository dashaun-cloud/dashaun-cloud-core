package cloud.dashaun.core.dtrack.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param url the base URL of the OWASP Dependency-Track instance
 * @param apiKey the API key for portfolio updates; the release pipelines use separate upload-only keys
 * @param reconcile reconcile configuration
 */
@ConfigurationProperties("dtrack")
record DtrackProperties(@DefaultValue("https://dependencytrack.dashaun.cloud") String url,
        @DefaultValue("") String apiKey, @DefaultValue Reconcile reconcile) {

    /**
     * @param enabled whether the reconciler runs at all
     * @param dryRun record decisions without calling Dependency-Track
     * @param action what to do with stale versions
     * @param interval between sweeps
     * @param onStartup run a sweep as soon as the context is ready
     */
    record Reconcile(@DefaultValue("false") boolean enabled, @DefaultValue("true") boolean dryRun,
            @DefaultValue Action action, @DefaultValue("1h") Duration interval,
            @DefaultValue("true") boolean onStartup) {

        enum Action {
            INACTIVATE,
            DELETE
        }
    }
}
