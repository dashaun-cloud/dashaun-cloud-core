package cloud.dashaun.core.delivery.internal;

import java.util.List;

import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.delivery.DeliveryStrategy;
import org.springframework.stereotype.Component;

/**
 * Handles static site delivery through an existing GitHub Actions publisher workflow.
 * Managed Spring release tags remain owned by Advisor Promote (CF_DEPLOY_VERIFIED).
 */
@Component
class HugoSiteDeliveryStrategy implements DeliveryStrategy {

    @Override
    public boolean supports(ProjectEntry.PublisherType publisherType) {
        return publisherType == ProjectEntry.PublisherType.GITHUB_ACTIONS_EXISTING;
    }

    @Override
    public List<String> requiredChecks(ProjectEntry project) {
        return project.checks();
    }

    @Override
    public String workflowName(ProjectEntry project) {
        String wf = project.publisher().workflow();
        return wf == null || wf.isBlank() ? "Build and Deploy" : wf;
    }
}
