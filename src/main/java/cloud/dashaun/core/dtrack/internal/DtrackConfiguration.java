package cloud.dashaun.core.dtrack.internal;

import cloud.dashaun.core.chronicle.ProductionState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the Dependency-Track reconciler. Everything stays off unless {@code dtrack.reconcile.enabled} is
 * true, so the feature ships inert and existing deployments are untouched.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "dtrack.reconcile.enabled", havingValue = "true")
@EnableConfigurationProperties(DtrackProperties.class)
@EnableScheduling
class DtrackConfiguration {

    @Bean
    DtrackClient dtrackClient(DtrackProperties properties, JsonMapper jsonMapper) {
        return new RestDtrackClient(properties.url(), properties.apiKey(), jsonMapper);
    }

    @Bean
    Reconciler dtrackReconciler(ProductionState productionState, DtrackClient client, DtrackProperties properties,
            ReconcileAudit audit) {
        return new Reconciler(productionState, client, properties, audit);
    }
}
