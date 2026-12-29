package cloud.dashaun.core.delivery;

import java.util.List;

import cloud.dashaun.core.catalog.ProjectEntry;

public interface DeliveryStrategy {

    boolean supports(ProjectEntry.PublisherType publisherType);

    List<String> requiredChecks(ProjectEntry project);

    String workflowName(ProjectEntry project);
}
