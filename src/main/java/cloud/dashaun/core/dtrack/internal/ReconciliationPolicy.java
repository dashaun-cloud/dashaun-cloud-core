package cloud.dashaun.core.dtrack.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

/**
 * Decides which Dependency-Track project versions are stale relative to what the Chronicle says is running
 * in production. The decision is conservative by design: a version is only stale when every foundation with
 * deployment evidence is past it, and versions without Chronicle evidence are never touched.
 */
final class ReconciliationPolicy {

    record Release(String version, Instant releasedAt) {}

    record Deployment(String version, Instant deployedAt, String foundation) {}

    enum Status {
        /** The version is what is running on at least one foundation. */
        KEEP_PRODUCTION,
        /** The version was released after the latest deployment on at least one foundation. */
        KEEP_IN_FLIGHT,
        /** The repository has no deployment evidence at all. */
        KEEP_NO_DEPLOY,
        /** The version has no RELEASE event, so its staleness cannot be established. */
        KEEP_NO_EVIDENCE,
        /** The version is released and no longer production anywhere. */
        STALE
    }

    record Decision(String version, Status status, String note, @Nullable String productionVersion,
            @Nullable String foundation) {}

    List<Decision> decide(Collection<String> dtVersions, List<Release> releases, List<Deployment> deployments) {
        Map<String, Instant> releasedAt = releases.stream().collect(Collectors.toUnmodifiableMap(
                Release::version, Release::releasedAt, (first, second) -> first.isAfter(second) ? first : second));
        var latest = deployments.stream().max(Comparator.comparing(Deployment::deployedAt)).orElse(null);

        List<Decision> decisions = new ArrayList<>();
        for (String version : dtVersions) {
            // Only the newest DEPLOYED version on any foundation is production; older versions that once
            // deployed were superseded, so they fall through to the staleness check.
            deployments.stream()
                    .filter(d -> d.version().equals(version))
                    .max(Comparator.comparing(Deployment::deployedAt))
                    .filter(d -> d.deployedAt().equals(latest.deployedAt()))
                    .ifPresentOrElse(
                            d -> decisions.add(new Decision(version, Status.KEEP_PRODUCTION,
                                    "production on " + d.foundation(), version, d.foundation())),
                            () -> decisions.add(decideStale(version, releasedAt.get(version), deployments, latest)));
        }
        return decisions;
    }

    private Decision decideStale(String version, @Nullable Instant released, List<Deployment> deployments,
            @Nullable Deployment latest) {
        if (deployments.isEmpty()) {
            return new Decision(version, Status.KEEP_NO_DEPLOY, "no deployment evidence for this repository",
                    null, null);
        }
        if (released == null) {
            return new Decision(version, Status.KEEP_NO_EVIDENCE, "no RELEASE event for this version",
                    latest.version(), latest.foundation());
        }
        var inFlight = deployments.stream().filter(d -> !released.isBefore(d.deployedAt()))
                .max(Comparator.comparing(Deployment::deployedAt));
        return inFlight.map(d -> new Decision(version, Status.KEEP_IN_FLIGHT,
                "released after the latest deployment to " + d.foundation(), version, d.foundation()))
                .orElseGet(() -> new Decision(version, Status.STALE,
                        "released before the latest deployment of " + latest.version() + " to " + latest.foundation(),
                        latest.version(), latest.foundation()));
    }
}
