package cloud.dashaun.core.chronicle;

import java.time.Instant;
import java.util.List;

/**
 * Read-only view of what was released and what was deployed, as recorded in the Chronicle. Other modules
 * use it to reason about production state; it never writes.
 */
public interface ProductionState {

    /** A RELEASE event: the released version and when the Chronicle recorded it. */
    record ReleasedVersion(String version, Instant releasedAt) {}

    /**
     * The latest successful deployment (LAUNCH with {@code event=DEPLOYED}) on a foundation: the deployed
     * version, when it was recorded, and the foundation. The version comes from the structured
     * {@code details.version} when present and from the deploy summary otherwise.
     */
    record DeployedVersion(String version, Instant deployedAt, String foundation) {}

    /** Every repository that has RELEASE or LAUNCH events. */
    List<String> repositories();

    /** RELEASE events for the repository, newest first. Empty when the repository has none. */
    List<ReleasedVersion> releases(String repo);

    /** The latest DEPLOYED launch per foundation for the repository. Empty when the repository has never deployed. */
    List<DeployedVersion> deployments(String repo);
}
