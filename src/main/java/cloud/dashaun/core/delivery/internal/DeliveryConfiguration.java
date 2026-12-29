package cloud.dashaun.core.delivery.internal;

import java.util.Optional;

import cloud.dashaun.core.delivery.DeliveryGateway;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.PrRevision;
import cloud.dashaun.core.delivery.SmokeCheckResult;
import cloud.dashaun.core.delivery.WorkflowRunStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DeliveryConfiguration {

    @Bean
    @ConditionalOnMissingBean
    DeliveryGateway defaultDeliveryGateway() {
        return new DeliveryGateway() {
            @Override
            public PrRevision fetchPrRevision(String repository, int prNumber) {
                throw new UnsupportedOperationException("Configure a DeliveryGateway adapter for live GitHub delivery");
            }

            @Override
            public String mergePr(String repository, int prNumber, String expectedHeadSha) {
                throw new UnsupportedOperationException("Configure a DeliveryGateway adapter for live GitHub delivery");
            }

            @Override
            public Optional<WorkflowRunStatus> findWorkflowRun(String repository, String workflowName, String headSha) {
                return Optional.empty();
            }

            @Override
            public SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery) {
                throw new UnsupportedOperationException("Configure a DeliveryGateway adapter for live smoke checks");
            }

            @Override
            public String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason) {
                throw new UnsupportedOperationException("Configure a DeliveryGateway adapter for live recovery");
            }
        };
    }
}
