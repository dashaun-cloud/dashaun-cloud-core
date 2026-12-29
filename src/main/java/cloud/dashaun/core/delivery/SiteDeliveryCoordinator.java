package cloud.dashaun.core.delivery;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

public interface SiteDeliveryCoordinator {

    CheckResult recordCheck(CheckResult check);

    List<CheckResult> checksForRevision(String jobId, String baseSha, String headSha);

    boolean hasFreshRequiredChecks(String jobId, PrRevision liveRevision);

    DeliveryRecord mergeWhenVerified(String jobId, int prNumber, String previousHealthySha, Duration lockTtl);

    DeliveryRecord observeDeploymentAndSmoke(String jobId);

    DeliveryRecord recoverThroughExistingDelivery(String jobId, String reason);

    Optional<DeliveryRecord> findByJobId(String jobId);
}
