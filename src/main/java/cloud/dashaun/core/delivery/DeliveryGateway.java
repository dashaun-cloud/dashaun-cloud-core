package cloud.dashaun.core.delivery;

import java.util.Optional;

public interface DeliveryGateway {

    PrRevision fetchPrRevision(String repository, int prNumber);

    String mergePr(String repository, int prNumber, String expectedHeadSha);

    Optional<WorkflowRunStatus> findWorkflowRun(String repository, String workflowName, String headSha);

    SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery);

    String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason);
}
