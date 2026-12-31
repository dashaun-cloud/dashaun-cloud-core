package cloud.dashaun.core.scheduler;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryGateway;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.PrRevision;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.delivery.SmokeCheckResult;
import cloud.dashaun.core.delivery.WorkflowRunStatus;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.PatchProposal;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.publisher.PrWriteGateway;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import cloud.dashaun.core.publisher.VerifiedPatch;
import cloud.dashaun.core.reconcile.FactoryReconciler;
import cloud.dashaun.core.scheduler.ContinuousScheduler.ScheduleCycleResult;
import cloud.dashaun.core.scheduler.ContinuousScheduler.SchedulerMetrics;
import cloud.dashaun.core.scheduler.ContinuousScheduler.WorkRequest;
import cloud.dashaun.core.scheduler.ScheduledWorkItem.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "factory.catalog.projects[0].domain=dashaun.com",
        "factory.catalog.projects[0].repository=dashaun/dashaun-hugo-src",
        "factory.catalog.projects[0].default-branch=main",
        "factory.catalog.projects[0].build-profile=hugo-extended",
        "factory.catalog.projects[0].checks[0]=hugo-build",
        "factory.catalog.projects[0].checks[1]=menu-links",
        "factory.catalog.projects[0].checks[2]=smoke-http",
        "factory.catalog.projects[0].publisher.type=GITHUB_ACTIONS_EXISTING",
        "factory.catalog.projects[0].publisher.target=dashaun/dashaun.github.io",
        "factory.catalog.projects[0].publisher.workflow=Build and Deploy",
        "factory.catalog.projects[0].policy-version=factory-003-v1",
        "factory.catalog.projects[0].enabled=true",
        "factory.catalog.projects[1].domain=core.dashaun.cloud",
        "factory.catalog.projects[1].repository=dashaun-cloud/dashaun-cloud-core",
        "factory.catalog.projects[1].default-branch=main",
        "factory.catalog.projects[1].build-profile=java25-maven",
        "factory.catalog.projects[1].checks[0]=test",
        "factory.catalog.projects[1].publisher.type=CF_DEPLOY_VERIFIED",
        "factory.catalog.projects[1].publisher.target=dashaun-cloud/prod",
        "factory.catalog.projects[1].publisher.workflow=deploy.yml",
        "factory.catalog.projects[1].policy-version=factory-003-v1",
        "factory.catalog.projects[1].enabled=true",
        "factory.scheduler.max-global-concurrency=2",
        "factory.scheduler.max-per-repo-concurrency=1",
        "factory.scheduler.max-gpu-units=1",
        "factory.scheduler.default-max-attempts=2",
        "factory.scheduler.max-changes-per-repo-per-window=2",
        "factory.scheduler.quarantine-failure-threshold=2"
})
@Import({ PostgresTestConfiguration.class, ContinuousSchedulerTests.SchedulerStubConfiguration.class })
class ContinuousSchedulerTests {

    private static final String BASE_SHA = "1111111111111111111111111111111111111111";
    private static final String HEAD_SHA = "2222222222222222222222222222222222222222";
    private static final String MERGE_SHA = "3333333333333333333333333333333333333333";
    private static final String REVERT_SHA = "4444444444444444444444444444444444444444";
    private static final String VALID_DIFF = """
            diff --git a/hugo.toml b/hugo.toml
            --- a/hugo.toml
            +++ b/hugo.toml
            @@ -1,2 +1,2 @@
            -weight = 20
            +weight = 30
            """;

    @Autowired ContinuousScheduler scheduler;
    @Autowired FactoryJobs jobs;
    @Autowired TrustedPrPublisher publisher;
    @Autowired SiteDeliveryCoordinator delivery;
    @Autowired FactoryReconciler reconciler;
    @Autowired PauseControl pauseControl;
    @Autowired ToggleDeliveryGateway deliveryGateway;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void resetState() {
        deliveryGateway.smokePasses.set(true);
    }

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_repo_quarantine").update();
        jdbc.sql("DELETE FROM factory_work_queue").update();
        jdbc.sql("DELETE FROM factory_dispatch_dedupe").update();
        jdbc.sql("DELETE FROM factory_dispatch_outbox").update();
        jdbc.sql("DELETE FROM factory_reconcile_checkpoints").update();
        jdbc.sql("DELETE FROM factory_project_reconciliations").update();
        jdbc.sql("DELETE FROM factory_outcome_records").update();
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
        jdbc.sql("DELETE FROM factory_pause_state").update();
        jdbc.sql("DELETE FROM factory_deliveries").update();
        jdbc.sql("DELETE FROM factory_pr_checks").update();
        jdbc.sql("DELETE FROM factory_repository_merge_locks").update();
        jdbc.sql("DELETE FROM factory_publications").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void prioritizesIncidentsPatchesRequestsAndEnforcesConcurrencyGpuAndIdleQueue() {
        Instant now = Instant.now();

        // Empty queue reports idle
        ScheduleCycleResult empty = scheduler.scheduleNext(now);
        assertThat(empty.idle()).isTrue();
        assertThat(empty.dispatched()).isEmpty();

        // Enqueue in reverse priority order across two repositories
        ScheduledWorkItem improvement = scheduler.enqueue(new WorkRequest(
                "w-impr", "core.dashaun.cloud", WorkPriority.SMALL_IMPROVEMENT, BASE_SHA,
                "Tighten README wording", null, List.of("README.md"), 0, new BigDecimal("0.0500"), 2)).item();
        ScheduledWorkItem explicit = scheduler.enqueue(new WorkRequest(
                "w-req", "dashaun.com", WorkPriority.EXPLICIT_REQUEST, BASE_SHA,
                "Update work page ordering", null, List.of("hugo.toml"), 1, new BigDecimal("0.1200"), 2)).item();
        ScheduledWorkItem patch = scheduler.enqueue(new WorkRequest(
                "w-cve", "core.dashaun.cloud", WorkPriority.SECURITY_PATCH, BASE_SHA,
                "Patch CVE-2026-9001 dependency", "CVE-2026-9001", List.of("pom.xml"), 1, new BigDecimal("0.1500"), 2)).item();
        ScheduledWorkItem incident = scheduler.enqueue(new WorkRequest(
                "w-inc", "dashaun.com", WorkPriority.INCIDENT, BASE_SHA,
                "Restore broken homepage link", null, List.of("hugo.toml"), 1, new BigDecimal("0.2000"), 2)).item();

        // Cycle 1: INCIDENT (gpu=1, dashaun.com) dispatches first; patch (gpu=1) and explicit (same repo + gpu=1) wait;
        // improvement (gpu=0, core.dashaun.cloud) fits remaining concurrency=1 & gpu=0!
        ScheduleCycleResult cycle1 = scheduler.scheduleNext(now);
        assertThat(cycle1.idle()).isFalse();
        assertThat(cycle1.dispatched()).extracting(ScheduledWorkItem::id)
                .containsExactly(incident.id(), improvement.id());
        assertThat(cycle1.skippedDueToBounds()).isEqualTo(2);

        // Complete both active items; cycle 2 dispatches SECURITY_PATCH before EXPLICIT_REQUEST (still GPU bounded to 1!)
        scheduler.recordAccepted(incident.id(), new BigDecimal("0.1800"), false);
        scheduler.recordAccepted(improvement.id(), new BigDecimal("0.0400"), false);

        ScheduleCycleResult cycle2 = scheduler.scheduleNext(now.plusSeconds(10));
        assertThat(cycle2.dispatched()).extracting(ScheduledWorkItem::id).containsExactly(patch.id());
        assertThat(cycle2.skippedDueToBounds()).isEqualTo(1);

        // Complete patch; cycle 3 dispatches explicit request
        scheduler.recordAccepted(patch.id(), new BigDecimal("0.1400"), false);
        ScheduleCycleResult cycle3 = scheduler.scheduleNext(now.plusSeconds(20));
        assertThat(cycle3.dispatched()).extracting(ScheduledWorkItem::id).containsExactly(explicit.id());

        // Complete explicit request; next cycle is idle
        scheduler.recordAccepted(explicit.id(), new BigDecimal("0.1200"), true);
        assertThat(scheduler.scheduleNext(now.plusSeconds(30)).idle()).isTrue();

        // Per-repo rolling window cap (maxChangesPerRepoPerWindow=2 for dashaun.com already hit by incident + explicit)
        scheduler.enqueue(new WorkRequest(
                "w-cap-3", "dashaun.com", WorkPriority.EXPLICIT_REQUEST, BASE_SHA,
                "Third change in same window", null, List.of("hugo.toml"), 0, new BigDecimal("0.0500"), 2));
        ScheduleCycleResult capped = scheduler.scheduleNext(now.plusSeconds(40));
        assertThat(capped.idle()).isTrue();
        assertThat(capped.skippedDueToBounds()).isEqualTo(1);

        // Verify cost per accepted change and intervention rate:
        // Total cost = 0.18 + 0.04 + 0.14 + 0.12 = 0.4800 across 4 accepted changes = 0.1200/change; 1/4 = 0.25 intervention rate
        SchedulerMetrics metrics = scheduler.metrics();
        assertThat(metrics.acceptedChanges()).isEqualTo(4L);
        assertThat(metrics.humanInterventions()).isEqualTo(1L);
        assertThat(metrics.totalCostUsd()).isEqualByComparingTo("0.4800");
        assertThat(metrics.costPerAcceptedChangeUsd()).isEqualByComparingTo("0.1200");
        assertThat(metrics.interventionRate()).isEqualTo(0.25);
    }

    @Test
    void exercisesVulnerabilityUpdateVerificationRollbackQuarantineAndPause() {
        Instant now = Instant.now();

        // 1. Vulnerability update -> verification -> green delivery -> Chronicle outcome
        ScheduledWorkItem cveWork = scheduler.enqueue(new WorkRequest(
                "w-cve-live", "dashaun.com", WorkPriority.SECURITY_PATCH, BASE_SHA,
                "Patch CVE-2026-4242 in site theme", "CVE-2026-4242", List.of("hugo.toml"), 1, new BigDecimal("0.2000"), 2)).item();
        ScheduleCycleResult dispatchedCve = scheduler.scheduleNext(now);
        assertThat(dispatchedCve.dispatched()).hasSize(1);
        String cveJobId = dispatchedCve.dispatched().get(0).jobId();

        jobs.transition(cveJobId, JobState.QUEUED, "queued");
        jobs.claimLease(cveJobId, "dispatcher-opencode", Duration.ofMinutes(5), "cf-task-cve-1");
        jobs.transition(cveJobId, JobState.VALIDATING, "patch applied");
        publisher.publish(new PatchProposal(
                cveJobId, "factory/cve-4242", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"),
                "Patch CVE-2026-4242", "Apply security patch", "Verified."));
        for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
            delivery.recordCheck(new CheckResult(
                    cveJobId, "dashaun/dashaun-hugo-src", 9, BASE_SHA, HEAD_SHA, check, true, "ok", now));
        }
        jobs.transition(cveJobId, JobState.REVIEWING, "checks green");
        jobs.transition(cveJobId, JobState.MERGING, "merging");
        delivery.mergeWhenVerified(cveJobId, 9, BASE_SHA, Duration.ofMinutes(2));
        jobs.transition(cveJobId, JobState.DEPLOYING, "merged");
        assertThat(delivery.observeDeploymentAndSmoke(cveJobId).state()).isEqualTo(DeliveryRecord.State.VERIFIED);
        jobs.transition(cveJobId, JobState.VERIFIED, "smoke passed");
        assertThat(reconciler.recordOutcome(cveJobId, "Patched CVE-2026-4242", Visibility.PUBLIC).newlyRecorded()).isTrue();
        scheduler.recordAccepted(cveWork.id(), new BigDecimal("0.2000"), false);

        // 2. Smoke failure -> rollback through existing delivery -> retry failure -> automatic repo quarantine
        deliveryGateway.smokePasses.set(false);
        ScheduledWorkItem badUpdate = scheduler.enqueue(new WorkRequest(
                "w-rollback", "dashaun.com", WorkPriority.SECURITY_PATCH, BASE_SHA,
                "Patch CVE-2026-7777 that fails smoke", "CVE-2026-7777", List.of("hugo.toml"), 1, new BigDecimal("0.1000"), 2)).item();
        String badJobId = scheduler.scheduleNext(now.plusSeconds(5)).dispatched().get(0).jobId();
        jobs.transition(badJobId, JobState.QUEUED, "queued");
        jobs.claimLease(badJobId, "dispatcher-opencode", Duration.ofMinutes(5), "cf-task-bad-1");
        jobs.transition(badJobId, JobState.VALIDATING, "patch applied");
        publisher.publish(new PatchProposal(
                badJobId, "factory/cve-7777", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"),
                "Patch CVE-2026-7777", "Apply patch", "Verified."));
        for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
            delivery.recordCheck(new CheckResult(
                    badJobId, "dashaun/dashaun-hugo-src", 10, BASE_SHA, HEAD_SHA, check, true, "ok", now));
        }
        jobs.transition(badJobId, JobState.REVIEWING, "checks green");
        jobs.transition(badJobId, JobState.MERGING, "merging");
        delivery.mergeWhenVerified(badJobId, 10, BASE_SHA, Duration.ofMinutes(2));
        jobs.transition(badJobId, JobState.DEPLOYING, "merged");
        assertThat(delivery.observeDeploymentAndSmoke(badJobId).state()).isEqualTo(DeliveryRecord.State.SMOKE_FAILED);

        deliveryGateway.smokePasses.set(true);
        assertThat(delivery.recoverThroughExistingDelivery(badJobId, "smoke check failed").state())
                .isEqualTo(DeliveryRecord.State.ROLLED_BACK);
        jobs.transition(badJobId, JobState.ROLLED_BACK, "reverted");
        scheduler.recordRolledBack(badUpdate.id(), new BigDecimal("0.1000"), false, "smoke failed; rolled back");

        // Second consecutive failure exhausts retry budget (maxAttempts=2) -> QUARANTINED item + repo quarantined
        ScheduledWorkItem repeatFail = scheduler.enqueue(new WorkRequest(
                "w-quarantine", "dashaun.com", WorkPriority.EXPLICIT_REQUEST, BASE_SHA,
                "Repeatedly failing change", null, List.of("hugo.toml"), 0, new BigDecimal("0.1000"), 2)).item();
        scheduler.scheduleNext(now.plusSeconds(10));
        ScheduledWorkItem retry1 = scheduler.recordFailure(repeatFail.id(), new BigDecimal("0.0500"), false, "attempt 1 failed");
        assertThat(retry1.status()).isEqualTo(Status.QUEUED);
        scheduler.scheduleNext(now.plusSeconds(15));
        ScheduledWorkItem quarantined = scheduler.recordFailure(repeatFail.id(), new BigDecimal("0.0500"), true, "attempt 2 failed");
        assertThat(quarantined.status()).isEqualTo(Status.QUARANTINED);
        assertThat(scheduler.isRepositoryQuarantined("dashaun/dashaun-hugo-src")).isTrue();

        // New work on quarantined repo is skipped cleanly
        ScheduledWorkItem blockedByQuarantine = scheduler.enqueue(new WorkRequest(
                "w-after-quarantine", "dashaun.com", WorkPriority.INCIDENT, BASE_SHA,
                "Blocked while quarantined", null, List.of("hugo.toml"), 0, new BigDecimal("0.0500"), 2)).item();
        ScheduleCycleResult quarantinedCycle = scheduler.scheduleNext(now.plusSeconds(20));
        assertThat(quarantinedCycle.idle()).isTrue();
        assertThat(quarantinedCycle.skippedDueToPauseOrQuarantine()).isEqualTo(1);

        // Release quarantine, then test global pause
        scheduler.releaseQuarantine("dashaun/dashaun-hugo-src");
        assertThat(scheduler.isRepositoryQuarantined("dashaun/dashaun-hugo-src")).isFalse();

        pauseControl.pauseGlobal("operator emergency stop");
        ScheduleCycleResult pausedCycle = scheduler.scheduleNext(now.plusSeconds(25));
        assertThat(pausedCycle.idle()).isTrue();
        assertThat(pausedCycle.skippedDueToPauseOrQuarantine()).isEqualTo(1);

        // Resume global pause -> queued incident dispatches immediately
        pauseControl.resumeGlobal();
        ScheduleCycleResult resumedCycle = scheduler.scheduleNext(now.plusSeconds(30));
        assertThat(resumedCycle.dispatched()).extracting(ScheduledWorkItem::id).containsExactly(blockedByQuarantine.id());

        // Check telemetry: 1 accepted, 1 rolled back, 1 quarantined; total cost = 0.20 + 0.10 + 0.10 = 0.40; 1/3 intervention
        SchedulerMetrics metrics = scheduler.metrics();
        assertThat(metrics.acceptedChanges()).isEqualTo(1L);
        assertThat(metrics.rolledBackChanges()).isEqualTo(1L);
        assertThat(metrics.quarantinedItems()).isEqualTo(1L);
        assertThat(metrics.totalCostUsd()).isEqualByComparingTo("0.4000");
        assertThat(metrics.costPerAcceptedChangeUsd()).isEqualByComparingTo("0.4000");
        assertThat(metrics.interventionRate()).isBetween(0.33, 0.34);
    }

    static class ToggleDeliveryGateway implements DeliveryGateway {

        final AtomicBoolean smokePasses = new AtomicBoolean(true);

        @Override
        public PrRevision fetchPrRevision(String repository, int prNumber) {
            return new PrRevision(prNumber, BASE_SHA, HEAD_SHA, true);
        }

        @Override
        public String mergePr(String repository, int prNumber, String expectedHeadSha) {
            return MERGE_SHA;
        }

        @Override
        public Optional<WorkflowRunStatus> findWorkflowRun(String repository, String workflowName, String headSha) {
            return Optional.of(new WorkflowRunStatus(
                    52999999999L, workflowName, headSha, "completed", "success",
                    "https://github.com/" + repository + "/actions/runs/52999999999"));
        }

        @Override
        public SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery) {
            return smokePasses.get()
                    ? new SmokeCheckResult(true, 200, "https://" + domain + "/ healthy", Instant.now())
                    : new SmokeCheckResult(false, 503, "https://" + domain + "/ smoke failed", Instant.now());
        }

        @Override
        public String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason) {
            return REVERT_SHA;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SchedulerStubConfiguration {

        @Bean
        @Primary
        ToggleDeliveryGateway toggleDeliveryGateway() {
            return new ToggleDeliveryGateway();
        }

        @Bean
        @Primary
        GitHubAppTokenBroker stubTokenBroker() {
            return new GitHubAppTokenBroker() {
                @Override
                public ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope) {
                    return new ScopedInstallationToken("ghs_f13_fixture", repository, scope,
                            scope.permissions(), Instant.now().plusSeconds(3600));
                }

                @Override
                public void revokeToken(String token) {
                }
            };
        }

        @Bean
        @Primary
        PrWriteGateway stubPrWriteGateway() {
            return new PrWriteGateway() {
                @Override
                public Optional<String> currentBranchHeadSha(
                        String repository, String branch, ScopedInstallationToken token) {
                    return Optional.empty();
                }

                @Override
                public CreatedPr applySingleCommitAndOpenPr(
                        VerifiedPatch verifiedPatch, PatchProposal proposal, ScopedInstallationToken token) {
                    int pr = proposal.targetBranch().contains("7777") ? 10 : 9;
                    return new CreatedPr(HEAD_SHA, pr, "https://github.com/" + verifiedPatch.repository() + "/pull/" + pr);
                }
            };
        }
    }
}
