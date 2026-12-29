package cloud.dashaun.core.publisher;

import java.util.Optional;

public interface TrustedPrPublisher {

    PublicationRecord publish(PatchProposal proposal);

    Optional<PublicationRecord> findByJobId(String jobId);
}
