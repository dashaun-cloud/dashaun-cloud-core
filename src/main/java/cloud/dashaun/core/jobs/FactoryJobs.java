package cloud.dashaun.core.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

public interface FactoryJobs {

    SubmitResult submit(JobSubmission submission);

    Optional<FactoryJob> findById(String jobId);

    Optional<FactoryJob> findByRequestId(String requestId);

    List<FactoryJob> findActive();

    List<FactoryJob> findRecent(@Nullable String domain, int limit);

    List<FactoryJob> findRecoverableAfterRestart(Instant now);

    FactoryJob transition(String jobId, JobState targetState, @Nullable String reason);

    FactoryJob claimLease(String jobId, String leaseOwner, Duration ttl, @Nullable String cfTaskGuid);

    FactoryJob requestCancellation(String jobId, String reason);

    FactoryJob startNextAttempt(String jobId, String reason);

    List<JobTransition> transitions(String jobId);
}
