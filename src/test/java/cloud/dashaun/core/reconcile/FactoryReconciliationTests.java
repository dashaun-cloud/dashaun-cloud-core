package cloud.dashaun.core.reconcile;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.chronicle.EventDetails.FactoryOutcomeDetails;
import cloud.dashaun.core.delivery.CheckResult;
import cloud.dashaun.core.delivery.DeliveryGateway;
import cloud.dashaun.core.delivery.DeliveryRecord;
import cloud.dashaun.core.delivery.PrRevision;
import cloud.dashaun.core.delivery.SiteDeliveryCoordinator;
import cloud.dashaun.core.delivery.SmokeCheckResult;
import cloud.dashaun.core.delivery.WorkflowRunStatus;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobState;
import cloud.dashaun.core.jobs.JobSubmission;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.PatchProposal;
import cloud.dashaun.core.publisher.PrWriteGateway;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import cloud.dashaun.core.publisher.VerifiedPatch;
import cloud.dashaun.core.reconcile.FactoryReconciler.LifecycleSignal;
import cloud.dashaun.core.reconcile.FactoryReconciler.Outcome;
import cloud.dashaun.core.reconcile.FactoryReconciler.OutcomeRecord;
import cloud.dashaun.core.reconcile.FactoryReconciler.ProjectLink;
import cloud.dashaun.core.reconcile.FactoryReconciler.ReconcileAction;
import cloud.dashaun.core.reconcile.FactoryReconciler.ReconcileResult;
import cloud.dashaun.core.reconcile.FactoryReconciler.RecordOutcomeResult;
import cloud.dashaun.core.reconcile.FactoryReconciler.ReplayResult;
import cloud.dashaun.core.reconcile.FactoryReconciler.StaleReason;
import cloud.dashaun.core.reconcile.FactoryReconciler.StaleWorkItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import({ PostgresTestConfiguration.class, FactoryReconciliationTests.StubReconcileConfiguration.class })
class FactoryReconciliationTests {

    private static final String BASE_SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String HEAD_SHA = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String MERGE_SHA = "cccccccccccccccccccccccccccccccccccccccc";
    private static final String VALID_DIFF = """
            diff --git a/hugo.toml b/hugo.toml
            --- a/hugo.toml
            +++ b/hugo.toml
            @@ -1,2 +1,2 @@
            -weight = 20
            +weight = 30
            """;

    @Autowired FactoryReconciler reconciler;
    @Autowired FactoryJobs jobs;
    @Autowired TrustedPrPublisher publisher;
    @Autowired SiteDeliveryCoordinator delivery;
    @Autowired StubProjectStatusGateway projectGateway;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @BeforeEach
    void resetStubs() {
        projectGateway.reset();
    }

    @AfterEach
    void cleanTables() {
        jdbc.sql("DELETE FROM factory_reconcile_checkpoints").update();
        jdbc.sql("DELETE FROM factory_project_reconciliations").update();
        jdbc.sql("DELETE FROM factory_outcome_records").update();
        jdbc.sql("DELETE FROM event_publication").update();
        jdbc.sql("DELETE FROM chronicle_events").update();
        jdbc.sql("DELETE FROM factory_deliveries").update();
        jdbc.sql("DELETE FROM factory_pr_checks").update();
        jdbc.sql("DELETE FROM factory_repository_merge_locks").update();
        jdbc.sql("DELETE FROM factory_publications").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void recordsSanitizedChronicleOutcomeWithRevisionsChecksAndDeploymentLinksAndDeduplicates() throws Exception {
        FactoryJob job = driveVerifiedJob("req-f10-verified-1", "factory/f10-verified-1");

        RecordOutcomeResult first = reconciler.recordOutcome(
                job.id(),
                "Verified navigation swap on dashaun.com",
                Visibility.PUBLIC);
        RecordOutcomeResult duplicate = reconciler.recordOutcome(
                job.id(),
                "Verified navigation swap on dashaun.com",
                Visibility.PUBLIC);

        assertThat(first.newlyRecorded()).isTrue();
        assertThat(duplicate.newlyRecorded()).isFalse();
        assertThat(duplicate.record().chronicleEventId()).isEqualTo(first.record().chronicleEventId());
        assertThat(first.record().outcome()).isEqualTo(Outcome.VERIFIED);

        ChronicleEvent event = first.chronicleEvent();
        assertThat(event.category()).isEqualTo(ChronicleEvent.Category.FACTORY);
        assertThat(event.domain()).isEqualTo("dashaun.com");
        assertThat(event.repo()).isEqualTo("dashaun/dashaun-hugo-src");
        FactoryOutcomeDetails details = (FactoryOutcomeDetails) event.details();
        assertThat(details.jobId()).isEqualTo(job.id());
        assertThat(details.baseSha()).isEqualTo(BASE_SHA);
        assertThat(details.headSha()).isEqualTo(HEAD_SHA);
        assertThat(details.mergeCommitSha()).isEqualTo(MERGE_SHA);
        assertThat(details.prNumber()).isEqualTo(5);
        assertThat(details.prUrl()).isEqualTo("https://github.com/dashaun/dashaun-hugo-src/pull/5");
        assertThat(details.deploymentUrl()).isEqualTo("https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464");
        assertThat(details.liveUrl()).isEqualTo("https://dashaun.com/");
        assertThat(details.passedChecks()).containsExactlyInAnyOrder("hugo-build", "menu-links", "smoke-http");
        assertThat(details.failedChecks()).isEmpty();

        assertThat(jdbc.sql("SELECT count(*) FROM chronicle_events WHERE category = 'FACTORY'").query(Long.class).single())
                .isEqualTo(1L);

        // Exposed cleanly through the existing Chronicle REST timeline
        mvc.perform(get("/api/v1/domains/dashaun.com/events").param("category", "FACTORY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].details.jobId").value(job.id()))
                .andExpect(jsonPath("$.events[0].details.mergeCommitSha").value(MERGE_SHA));
    }

    @Test
    void redactsSecretsPrivateIpsInternalHostsAndEmailsBeforePersistingChronicleEvents() {
        FactoryJob job = driveVerifiedJob("req-f10-redact-1", "factory/f10-redact-1");

        String sensitiveSummary = "Deployed from tetsube (100.64.12.9 / 192.168.1.44) by alice@internal.example "
                + "with Authorization: Bearer secret-jwt-token-999 and ghs_1234567890abcdef token=abc123 "
                + "referencing WORK_MEM and spark-dc25.internal";

        RecordOutcomeResult result = reconciler.recordOutcome(job.id(), sensitiveSummary, Visibility.PUBLIC);
        String summary = result.chronicleEvent().summary();

        assertThat(summary).contains("[REDACTED]");
        assertThat(summary).doesNotContain("tetsube");
        assertThat(summary).doesNotContain("100.64.12.9");
        assertThat(summary).doesNotContain("192.168.1.44");
        assertThat(summary).doesNotContain("alice@internal.example");
        assertThat(summary).doesNotContain("secret-jwt-token-999");
        assertThat(summary).doesNotContain("ghs_1234567890abcdef");
        assertThat(summary).doesNotContain("abc123");
        assertThat(summary).doesNotContain("WORK_MEM");
        assertThat(summary).doesNotContain("spark-dc25");
    }

    @Test
    void reconcilesGitHubStatusAcrossDuplicateMissedOutOfOrderEventsAndRemoteDrift() {
        FactoryJob job = submitJob("req-f10-reconcile-1");
        String itemId = "PVTI_f10_item_1";
        ProjectLink link = new ProjectLink(job.id(), itemId, "dashaun-cloud/dashaun-cloud-core#16");
        projectGateway.seed(itemId, ProjectStatus.READY);

        Instant baseNow = Instant.now();
        Instant t1 = baseNow.minusSeconds(120);
        Instant t2 = baseNow.minusSeconds(60);
        Instant t3 = baseNow.plusSeconds(10);

        // Advance durable state directly to VERIFIED (simulating missed RUNNING/REVIEWING/DEPLOYING events)
        completeJobThroughDelivery(job.id(), "factory/f10-reconcile-1");

        // Missed events catch-up: reconcileFromEvidence jumps directly to VERIFIED in one write
        ReconcileResult catchUp = reconciler.reconcileFromEvidence(link);
        assertThat(catchUp.action()).isEqualTo(ReconcileAction.UPDATED);
        assertThat(catchUp.previousRemoteStatus()).isEqualTo(ProjectStatus.READY);
        assertThat(catchUp.targetStatus()).isEqualTo(ProjectStatus.VERIFIED);
        assertThat(projectGateway.currentStatus(itemId)).isEqualTo(ProjectStatus.VERIFIED);
        assertThat(projectGateway.updateCount(itemId)).isEqualTo(1);

        // Duplicate event produces zero extra GitHub writes
        ReconcileResult duplicate = reconciler.reconcileEvent(link, new LifecycleSignal(job.id(), JobState.VERIFIED, t3));
        assertThat(duplicate.action()).isEqualTo(ReconcileAction.NO_OP_DUPLICATE);
        assertThat(projectGateway.updateCount(itemId)).isEqualTo(1);

        // Out-of-order delayed RUNNING and REVIEWING events never regress VERIFIED
        ReconcileResult lateRunning = reconciler.reconcileEvent(link, new LifecycleSignal(job.id(), JobState.RUNNING, t1));
        ReconcileResult lateReviewing = reconciler.reconcileEvent(link, new LifecycleSignal(job.id(), JobState.REVIEWING, t2));
        assertThat(lateRunning.action()).isEqualTo(ReconcileAction.IGNORED_OUT_OF_ORDER);
        assertThat(lateReviewing.action()).isEqualTo(ReconcileAction.IGNORED_OUT_OF_ORDER);
        assertThat(projectGateway.currentStatus(itemId)).isEqualTo(ProjectStatus.VERIFIED);
        assertThat(projectGateway.updateCount(itemId)).isEqualTo(1);

        // Remote manual drift back to RUNNING is corrected by evidence reconciliation
        projectGateway.seed(itemId, ProjectStatus.RUNNING);
        ReconcileResult driftFixed = reconciler.reconcileFromEvidence(link);
        assertThat(driftFixed.action()).isEqualTo(ReconcileAction.UPDATED);
        assertThat(driftFixed.previousRemoteStatus()).isEqualTo(ProjectStatus.RUNNING);
        assertThat(driftFixed.targetStatus()).isEqualTo(ProjectStatus.VERIFIED);
        assertThat(projectGateway.currentStatus(itemId)).isEqualTo(ProjectStatus.VERIFIED);
        assertThat(projectGateway.updateCount(itemId)).isEqualTo(2);
    }

    @Test
    void reportsStaleWorkForExpiredLeasesIdleJobsAndStalledDeliveriesWithRedaction() {
        // 1. Expired lease
        FactoryJob expiredLeaseJob = submitJob("req-f10-stale-lease");
        jobs.transition(expiredLeaseJob.id(), JobState.QUEUED, "queued");
        jobs.claimLease(expiredLeaseJob.id(), "dispatcher-opencode", Duration.ofSeconds(1), "cf-task-stale-1");

        // 2. Idle queued job with sensitive reason text
        FactoryJob idleJob = submitJob("req-f10-stale-idle");
        jobs.transition(idleJob.id(), JobState.BLOCKED, "blocked on tetsube");
        jdbc.sql("UPDATE factory_jobs SET updated_at = :oldTime, cancellation_reason = :reason WHERE id = :id")
                .param("oldTime", Instant.now().minus(Duration.ofHours(2)).atOffset(java.time.ZoneOffset.UTC))
                .param("reason", "waiting on kintsugi 10.0.0.12 token=secret999")
                .param("id", idleJob.id())
                .update();

        // 3. Stalled delivery (merged but workflow never completed)
        FactoryJob stalledDeliveryJob = submitJob("req-f10-stale-delivery");
        jobs.transition(stalledDeliveryJob.id(), JobState.QUEUED, "queued");
        jobs.claimLease(stalledDeliveryJob.id(), "dispatcher-opencode", Duration.ofHours(2), "cf-task-stale-2");
        jobs.transition(stalledDeliveryJob.id(), JobState.VALIDATING, "patch ready");
        publisher.publish(new PatchProposal(
                stalledDeliveryJob.id(), "factory/f10-stale-del", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"),
                "Stalled delivery", "Stalled delivery", "Verified."));
        for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
            delivery.recordCheck(new CheckResult(
                    stalledDeliveryJob.id(), "dashaun/dashaun-hugo-src", 5, BASE_SHA, HEAD_SHA, check, true, "ok", Instant.now()));
        }
        jobs.transition(stalledDeliveryJob.id(), JobState.REVIEWING, "checks green");
        jobs.transition(stalledDeliveryJob.id(), JobState.MERGING, "merging");
        delivery.mergeWhenVerified(stalledDeliveryJob.id(), 5, BASE_SHA, Duration.ofMinutes(2));
        jobs.transition(stalledDeliveryJob.id(), JobState.DEPLOYING, "merged");
        jdbc.sql("UPDATE factory_deliveries SET updated_at = :oldTime WHERE job_id = :id")
                .param("oldTime", Instant.now().minus(Duration.ofHours(2)).atOffset(java.time.ZoneOffset.UTC))
                .param("id", stalledDeliveryJob.id())
                .update();

        Instant futureNow = Instant.now().plus(Duration.ofMinutes(10));
        List<StaleWorkItem> stale = reconciler.reportStaleWork(Duration.ofMinutes(5), futureNow);

        assertThat(stale).anySatisfy(item -> {
            assertThat(item.jobId()).isEqualTo(expiredLeaseJob.id());
            assertThat(item.reason()).isEqualTo(StaleReason.LEASE_EXPIRED);
        });
        assertThat(stale).anySatisfy(item -> {
            assertThat(item.jobId()).isEqualTo(idleJob.id());
            assertThat(item.reason()).isEqualTo(StaleReason.IDLE_EXCEEDED);
            assertThat(item.sanitizedSummary()).contains("[REDACTED]")
                    .doesNotContain("kintsugi")
                    .doesNotContain("10.0.0.12")
                    .doesNotContain("secret999");
        });
        assertThat(stale).anySatisfy(item -> {
            assertThat(item.jobId()).isEqualTo(stalledDeliveryJob.id());
            assertThat(item.reason()).isEqualTo(StaleReason.DELIVERY_STALLED);
            assertThat(item.deliveryState()).isEqualTo(DeliveryRecord.State.MERGED);
        });
    }

    @Test
    void replaysDurableOutcomesFromLastAcknowledgedCheckpointAcrossPartialFailure() {
        FactoryJob job1 = driveVerifiedJob("req-f10-replay-1", "factory/f10-replay-1");
        FactoryJob job2 = submitJob("req-f10-replay-2");
        jobs.requestCancellation(job2.id(), "operator cancelled");

        OutcomeRecord rec1 = reconciler.recordOutcome(job1.id(), "First verified", Visibility.PUBLIC).record();
        OutcomeRecord rec2 = reconciler.recordOutcome(job2.id(), "Second cancelled", Visibility.PUBLIC).record();

        List<String> delivered = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();

        // First replay acknowledges rec1, then fails on rec2 before acknowledging rec2
        assertThatThrownBy(() -> reconciler.replayOutcomesFromCheckpoint("github-projector", record -> {
            if (attempts.incrementAndGet() == 2) {
                throw new IllegalStateException("Simulated transient downstream failure");
            }
            delivered.add(record.jobId());
        })).isInstanceOf(IllegalStateException.class);

        assertThat(delivered).containsExactly(job1.id());
        assertThat(reconciler.checkpointFor("github-projector")).isEqualTo(rec1.seq());

        // Second replay resumes strictly after rec1's checkpoint and delivers only rec2
        ReplayResult resumed = reconciler.replayOutcomesFromCheckpoint("github-projector", record -> delivered.add(record.jobId()));
        assertThat(resumed.previousSeq()).isEqualTo(rec1.seq());
        assertThat(resumed.acknowledgedSeq()).isEqualTo(rec2.seq());
        assertThat(resumed.replayedCount()).isEqualTo(1);
        assertThat(delivered).containsExactly(job1.id(), job2.id());

        // Third replay is a clean no-op
        ReplayResult caughtUp = reconciler.replayOutcomesFromCheckpoint("github-projector", record -> delivered.add(record.jobId()));
        assertThat(caughtUp.replayedCount()).isZero();
        assertThat(caughtUp.acknowledgedSeq()).isEqualTo(rec2.seq());
    }

    private FactoryJob submitJob(String requestId) {
        JobPolicy policy = new JobPolicy("factory-002-v1", "opencode", 2, 300, List.of("hugo.toml"), 3);
        return jobs.submit(new JobSubmission(requestId, "dashaun.com", BASE_SHA, policy)).job();
    }

    private FactoryJob driveVerifiedJob(String requestId, String branch) {
        FactoryJob job = submitJob(requestId);
        completeJobThroughDelivery(job.id(), branch);
        return jobs.findById(job.id()).orElseThrow();
    }

    private void completeJobThroughDelivery(String jobId, String branch) {
        jobs.transition(jobId, JobState.QUEUED, "queued");
        jobs.claimLease(jobId, "dispatcher-opencode", Duration.ofMinutes(5), "cf-task-f10");
        jobs.transition(jobId, JobState.VALIDATING, "patch ready");
        publisher.publish(new PatchProposal(
                jobId, branch, BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"),
                "Swap Posts before Work", "Move Posts before Work", "Automated verification passed."));
        Instant checkedAt = Instant.now();
        for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
            delivery.recordCheck(new CheckResult(
                    jobId, "dashaun/dashaun-hugo-src", 5, BASE_SHA, HEAD_SHA, check, true, "passed", checkedAt));
        }
        jobs.transition(jobId, JobState.REVIEWING, "checks green");
        jobs.transition(jobId, JobState.MERGING, "merging");
        delivery.mergeWhenVerified(jobId, 5, BASE_SHA, Duration.ofMinutes(2));
        jobs.transition(jobId, JobState.DEPLOYING, "merged");
        DeliveryRecord verified = delivery.observeDeploymentAndSmoke(jobId);
        assertThat(verified.state()).isEqualTo(DeliveryRecord.State.VERIFIED);
        jobs.transition(jobId, JobState.VERIFIED, "smoke passed");
    }

    static class StubProjectStatusGateway implements ProjectStatusGateway {

        private final Map<String, ProjectStatus> statuses = new ConcurrentHashMap<>();
        private final Map<String, AtomicInteger> updates = new ConcurrentHashMap<>();

        void reset() {
            statuses.clear();
            updates.clear();
        }

        void seed(String itemId, ProjectStatus status) {
            statuses.put(itemId, status);
        }

        int updateCount(String itemId) {
            return updates.getOrDefault(itemId, new AtomicInteger()).get();
        }

        @Override
        public ProjectStatus currentStatus(String projectItemId) {
            return statuses.getOrDefault(projectItemId, ProjectStatus.BACKLOG);
        }

        @Override
        public void updateStatus(String projectItemId, ProjectStatus status, String sanitizedEvidenceNote) {
            statuses.put(projectItemId, status);
            updates.computeIfAbsent(projectItemId, k -> new AtomicInteger()).incrementAndGet();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubReconcileConfiguration {

        @Bean
        @Primary
        StubProjectStatusGateway stubProjectStatusGateway() {
            return new StubProjectStatusGateway();
        }

        @Bean
        @Primary
        GitHubAppTokenBroker stubTokenBroker() {
            return new GitHubAppTokenBroker() {
                @Override
                public ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope) {
                    return new ScopedInstallationToken("ghs_f10_fixture", repository, scope,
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
                    return new CreatedPr(HEAD_SHA, 5, "https://github.com/" + verifiedPatch.repository() + "/pull/5");
                }
            };
        }

        @Bean
        @Primary
        DeliveryGateway stubDeliveryGateway() {
            return new DeliveryGateway() {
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
                            52460806464L,
                            workflowName,
                            MERGE_SHA,
                            "completed",
                            "success",
                            "https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464"));
                }

                @Override
                public SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery) {
                    return new SmokeCheckResult(true, 200, "https://dashaun.com/ returned 200", Instant.now());
                }

                @Override
                public String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason) {
                    throw new UnsupportedOperationException("Not used");
                }
            };
        }
    }
}
