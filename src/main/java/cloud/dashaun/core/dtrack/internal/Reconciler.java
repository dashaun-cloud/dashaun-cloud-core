package cloud.dashaun.core.dtrack.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEventIngested;
import cloud.dashaun.core.chronicle.EventDetails;
import cloud.dashaun.core.chronicle.ProductionState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Keeps Dependency-Track project versions aligned with what the Chronicle says is running in production.
 * Reacts to DEPLOYED LAUNCH events (a deploy landing is what makes older versions stale), sweeps on a
 * schedule, and never touches a repository without deployment evidence.
 */
class Reconciler {

    private static final Logger log = LoggerFactory.getLogger(Reconciler.class);

    private final ProductionState productionState;
    private final DtrackClient client;
    private final DtrackProperties properties;
    private final ReconcileAudit audit;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    Reconciler(ProductionState productionState, DtrackClient client, DtrackProperties properties,
            ReconcileAudit audit) {
        this.productionState = productionState;
        this.client = client;
        this.properties = properties;
        this.audit = audit;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (properties.reconcile().onStartup()) {
            sweep("startup");
        }
    }

    @Scheduled(fixedDelayString = "${dtrack.reconcile.interval:5m}",
            initialDelayString = "${dtrack.reconcile.interval:5m}")
    public void scheduled() {
        sweep("schedule");
    }

    @ApplicationModuleListener
    public void on(ChronicleEventIngested publication) {
        ChronicleEvent event = publication.event();
        if (event.category() != ChronicleEvent.Category.LAUNCH
                || !(event.details() instanceof EventDetails.LaunchDetails launch)
                || !"DEPLOYED".equals(launch.event())) {
            return;
        }
        reconcile(event.repo(), "deployed-launch");
    }

    void sweep(String trigger) {
        List<String> repositories = productionState.repositories();
        log.info("Dependency-Track reconciliation sweep ({}): {} repositories", trigger, repositories.size());
        for (String repo : repositories) {
            try {
                reconcile(repo, trigger);
            }
            catch (RuntimeException exception) {
                log.error("Reconciliation failed for {}: {}", repo, exception.getMessage());
            }
        }
    }

    /**
     * Runs one repository through the policy. Returns the applied decisions, or an empty list when a
     * reconciliation for this repository is already in flight.
     */
    List<ReconciliationPolicy.Decision> reconcile(String repo, String trigger) {
        if (!running.add(repo)) {
            log.debug("Reconciliation of {} already running, skipping", repo);
            return List.of();
        }
        try {
            return reconcileNow(repo, trigger);
        }
        finally {
            running.remove(repo);
        }
    }

    private List<ReconciliationPolicy.Decision> reconcileNow(String repo, String trigger) {
        String name = artifactName(repo);
        List<DtrackClient.ProjectVersion> versions = client.versions(name);
        if (versions.isEmpty()) {
            log.debug("No Dependency-Track versions for {}", name);
            return List.of();
        }
        var policy = new ReconciliationPolicy();
        List<ReconciliationPolicy.Release> releases = productionState.releases(repo).stream()
                .map(r -> new ReconciliationPolicy.Release(r.version(), r.releasedAt()))
                .toList();
        List<ReconciliationPolicy.Deployment> deployments = productionState.deployments(repo).stream()
                .map(d -> new ReconciliationPolicy.Deployment(d.version(), d.deployedAt(), d.foundation()))
                .toList();
        List<ReconciliationPolicy.Decision> decisions = policy.decide(
                versions.stream().map(DtrackClient.ProjectVersion::version).toList(), releases, deployments);
        List<DtrackClient.ProjectVersion> current = new ArrayList<>(versions.size());
        for (ReconciliationPolicy.Decision decision : decisions) {
            apply(name, decision, find(versions, decision.version()), trigger).ifPresent(current::add);
        }
        applyLatest(repo, name, current, deployments, trigger);
        return decisions;
    }

    /**
     * Keeps the isLatest flag on the version the newest DEPLOYED launch reports, so the portfolio marks
     * the running release. The flag does not affect findings; it drifts whenever the flag is not managed,
     * which is why the sweep maintains it.
     */
    private void applyLatest(String repo, String name, List<DtrackClient.ProjectVersion> versions,
            List<ReconciliationPolicy.Deployment> deployments, String trigger) {
        deployments.stream()
                .max(Comparator.comparing(ReconciliationPolicy.Deployment::deployedAt))
                .ifPresent(deployment -> {
                    var target = versions.stream()
                            .filter(v -> v.version().equals(deployment.version()))
                            .findFirst();
                    if (target.isEmpty()) {
                        log.debug("No Dependency-Track version for the deployed {}: {}", name, deployment.version());
                        return;
                    }
                    for (var version : versions) {
                        boolean shouldHaveFlag = version.version().equals(deployment.version());
                        if (version.latest() == shouldHaveFlag) {
                            continue;
                        }
                        String note = shouldHaveFlag
                                ? "deployed version of " + repo + " carries the isLatest flag"
                                : "superseded by the deployed version " + deployment.version();
                        log.info("Latest flag {} {} -> {} [dry-run={}]", name, version.version(),
                                shouldHaveFlag ? "set" : "cleared", properties.reconcile().dryRun());
                        audit.record(name, version.version(), version.uuid(),
                                shouldHaveFlag ? "LATEST" : "LATEST", properties.reconcile().dryRun(), note);
                        if (!properties.reconcile().dryRun()) {
                            if (shouldHaveFlag) {
                                client.setLatest(version);
                            }
                            else {
                                client.clearLatest(version);
                            }
                        }
                    }
                });
    }

    private Optional<DtrackClient.ProjectVersion> apply(String name, ReconciliationPolicy.Decision decision,
            DtrackClient.ProjectVersion version, String trigger) {
        boolean dryRun = properties.reconcile().dryRun();
        if (decision.status() == ReconciliationPolicy.Status.STALE) {
            var action = properties.reconcile().action();
            if (action == DtrackProperties.Reconcile.Action.INACTIVATE && !version.active()) {
                log.debug("Already inactive in Dependency-Track: {} {}", name, decision.version());
                return Optional.of(version);
            }
            log.info("Stale version {} {} ({}): {} [dry-run={}]", name, decision.version(), action,
                    decision.note(), dryRun);
            audit.record(decision, version, action.name(), dryRun, trigger);
            if (action == DtrackProperties.Reconcile.Action.DELETE) {
                if (!dryRun) {
                    client.delete(version);
                }
                return Optional.empty();
            }
            if (!dryRun) {
                client.setInactive(version);
            }
            return Optional.of(version.withActive(false));
        }
        log.debug("Keep {} {}: {}", name, decision.version(), decision.note());
        return Optional.of(version);
    }

    private static DtrackClient.ProjectVersion find(List<DtrackClient.ProjectVersion> versions, String version) {
        return versions.stream().filter(v -> v.version().equals(version)).findFirst().orElseThrow();
    }

    private static String artifactName(String repo) {
        return repo.substring(repo.lastIndexOf('/') + 1);
    }
}
