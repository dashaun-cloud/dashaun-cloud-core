package cloud.dashaun.core.reconcile.internal;

import cloud.dashaun.core.reconcile.ProjectStatus;
import cloud.dashaun.core.reconcile.ProjectStatusGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReconcileConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ProjectStatusGateway defaultProjectStatusGateway() {
        return new ProjectStatusGateway() {
            @Override
            public ProjectStatus currentStatus(String projectItemId) {
                throw new UnsupportedOperationException(
                        "Configure a ProjectStatusGateway adapter for live GitHub Project reconciliation");
            }

            @Override
            public void updateStatus(String projectItemId, ProjectStatus status, String sanitizedEvidenceNote) {
                throw new UnsupportedOperationException(
                        "Configure a ProjectStatusGateway adapter for live GitHub Project reconciliation");
            }
        };
    }
}
