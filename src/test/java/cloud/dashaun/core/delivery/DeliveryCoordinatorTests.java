package cloud.dashaun.core.delivery;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.delivery.DeliveryRecord.SmokeStatus;
import cloud.dashaun.core.delivery.DeliveryRecord.State;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobSubmission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
        "factory.catalog.projects[0].policy-version=factory-001-v1",
        "factory.catalog.projects[0].enabled=true",
        "factory.catalog.projects[1].domain=core.dashaun.cloud",
        "factory.catalog.projects[1].repository=dashaun-cloud/dashaun-cloud-core",
        "factory.catalog.projects[1].default-branch=main",
        "factory.catalog.projects[1].build-profile=maven-java25",
        "factory.catalog.projects[1].checks[0]=maven-verify",
        "factory.catalog.projects[1].publisher.type=CF_DEPLOY_VERIFIED",
        "factory.catalog.projects[1].publisher.target=dashaun-cloud/prod",
        "factory.catalog.projects[1].policy-version=factory-001-v1",
        "factory.catalog.projects[1].enabled=true"
})
@Import({ PostgresTestConfiguration.class, DeliveryCoordinatorTests.StubDeliveryConfiguration.class })
class DeliveryCoordinatorTests {

    private static final String BASE_1 = "de9c5435002767433c6fdb8c3098620dbd9af801";
    private static final String BASE_2 = "2222222222222222222222222222222222222222";
    private static final String HEAD_1 = "f01f9fc96b6436f872b5ef0e5ac77b56d7187179";
    private static final String HEAD_2 = "3333333333333333333333333333333333333333";
    private static final String MERGE_SHA = "4444444444444444444444444444444444444444";
    private static final String REVERT_SHA = "5555555555555555555555555555555555555555";

    @Autowired FactoryJobs jobs;
    @Autowired SiteDeliveryCoordinator coordinator;
    @Autowired StubDeliveryGateway gateway;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void clean() {
        gateway.reset();
        jdbc.sql("DELETE FROM factory_repository_merge_locks").update();
        jdbc.sql("DELETE FROM factory_deliveries").update();
        jdbc.sql("DELETE FROM factory_pr_checks").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void bindsChecksToBothShasRejectsStaleResultsAndRetestsAfterBranchMovement() {
        FactoryJob job = submitSiteJob("req-f8-stale-1", BASE_1);
        recordAllSiteChecks(job.id(), 7, BASE_1, HEAD_1);

        // Simulated base movement: checks bound to BASE_1 must be rejected as stale
        gateway.liveRevision = new PrRevision(7, BASE_2, HEAD_1, true);
        assertThat(coordinator.hasFreshRequiredChecks(job.id(), gateway.liveRevision)).isFalse();
        assertThatThrownBy(() -> coordinator.mergeWhenVerified(job.id(), 7, BASE_2, Duration.ofMinutes(5)))
                .isInstanceOf(StaleVerificationException.class)
                .hasMessageContaining("stale");

        // Simulated head movement: checks bound to HEAD_1 must also be rejected as stale
        gateway.liveRevision = new PrRevision(7, BASE_2, HEAD_2, true);
        assertThatThrownBy(() -> coordinator.mergeWhenVerified(job.id(), 7, BASE_2, Duration.ofMinutes(5)))
                .isInstanceOf(StaleVerificationException.class);

        // Retest against (BASE_2, HEAD_2) -> merge proceeds cleanly
        recordAllSiteChecks(job.id(), 7, BASE_2, HEAD_2);
        gateway.nextMergeSha = MERGE_SHA;
        DeliveryRecord merged = coordinator.mergeWhenVerified(job.id(), 7, BASE_2, Duration.ofMinutes(5));
        assertThat(merged.state()).isEqualTo(State.MERGED);
        assertThat(merged.verifiedBaseSha()).isEqualTo(BASE_2);
        assertThat(merged.verifiedHeadSha()).isEqualTo(HEAD_2);
        assertThat(merged.mergeCommitSha()).isEqualTo(MERGE_SHA);
    }

    @Test
    void serializesMergesPerRepositoryAndTracksExistingGitHubActionsRunToVerified() {
        FactoryJob job1 = submitSiteJob("req-f8-ser-1", BASE_1);
        FactoryJob job2 = submitSiteJob("req-f8-ser-2", BASE_1);
        recordAllSiteChecks(job1.id(), 10, BASE_1, HEAD_1);
        recordAllSiteChecks(job2.id(), 11, BASE_1, HEAD_2);

        gateway.liveRevision = new PrRevision(10, BASE_1, HEAD_1, true);
        gateway.nextMergeSha = MERGE_SHA;
        coordinator.mergeWhenVerified(job1.id(), 10, BASE_1, Duration.ofMinutes(10));

        // Second PR in the SAME repository is serialized while job1 is deploying
        gateway.liveRevision = new PrRevision(11, BASE_1, HEAD_2, true);
        assertThatThrownBy(() -> coordinator.mergeWhenVerified(job2.id(), 11, BASE_1, Duration.ofMinutes(10)))
                .isInstanceOf(MergeSerializationException.class);

        // Simulated stale workflow run pointing to an old SHA is rejected
        gateway.runsBySha.put(MERGE_SHA, new WorkflowRunStatus(
                1001L, "Build and Deploy", BASE_1, "completed", "success", "https://github.com/run/1001"));
        assertThatThrownBy(() -> coordinator.observeDeploymentAndSmoke(job1.id()))
                .isInstanceOf(StaleVerificationException.class);

        // Matching workflow run succeeds + public smoke passes -> VERIFIED and merge lock released
        gateway.runsBySha.put(MERGE_SHA, new WorkflowRunStatus(
                1002L, "Build and Deploy", MERGE_SHA, "completed", "success", "https://github.com/run/1002"));
        gateway.smokePasses.set(true);

        DeliveryRecord verified = coordinator.observeDeploymentAndSmoke(job1.id());
        assertThat(verified.state()).isEqualTo(State.VERIFIED);
        assertThat(verified.smokeStatus()).isEqualTo(SmokeStatus.PASSED);
        assertThat(verified.workflowRunId()).isEqualTo(1002L);

        // Now job2 can acquire the repository merge lock
        gateway.nextMergeSha = REVERT_SHA;
        DeliveryRecord merged2 = coordinator.mergeWhenVerified(job2.id(), 11, MERGE_SHA, Duration.ofMinutes(10));
        assertThat(merged2.state()).isEqualTo(State.MERGED);
    }

    @Test
    void detectsFailedSmokeCheckAndRecoversThroughExistingDeliveryPath() {
        FactoryJob job = submitSiteJob("req-f8-recover-1", BASE_1);
        recordAllSiteChecks(job.id(), 12, BASE_1, HEAD_1);
        gateway.liveRevision = new PrRevision(12, BASE_1, HEAD_1, true);
        gateway.nextMergeSha = MERGE_SHA;
        coordinator.mergeWhenVerified(job.id(), 12, BASE_1, Duration.ofMinutes(10));

        gateway.runsBySha.put(MERGE_SHA, new WorkflowRunStatus(
                2001L, "Build and Deploy", MERGE_SHA, "completed", "success", "https://github.com/run/2001"));
        gateway.smokePasses.set(false);

        DeliveryRecord failed = coordinator.observeDeploymentAndSmoke(job.id());
        assertThat(failed.state()).isEqualTo(State.SMOKE_FAILED);
        assertThat(failed.smokeStatus()).isEqualTo(SmokeStatus.FAILED);

        // Trigger recovery: reverts merged revision so existing GitHub Actions republishes prior healthy site
        gateway.nextRevertSha = REVERT_SHA;
        DeliveryRecord recovering = coordinator.recoverThroughExistingDelivery(job.id(), "smoke nav check failed");
        assertThat(recovering.state()).isEqualTo(State.RECOVERING);
        assertThat(recovering.recoveryCommitSha()).isEqualTo(REVERT_SHA);
        assertThat(gateway.revertCalls.get()).isEqualTo(1);

        // Recovery workflow finishes + smoke passes -> ROLLED_BACK
        gateway.runsBySha.put(REVERT_SHA, new WorkflowRunStatus(
                2002L, "Build and Deploy", REVERT_SHA, "completed", "success", "https://github.com/run/2002"));
        gateway.smokePasses.set(true);

        DeliveryRecord rolledBack = coordinator.recoverThroughExistingDelivery(job.id(), "smoke nav check failed");
        assertThat(rolledBack.state()).isEqualTo(State.ROLLED_BACK);
        assertThat(rolledBack.recoveryRunId()).isEqualTo(2002L);
        assertThat(rolledBack.smokeStatus()).isEqualTo(SmokeStatus.PASSED);
        assertThat(gateway.revertCalls.get()).isEqualTo(1);
    }

    @Test
    void leavesManagedSpringReleaseTagsWithAdvisorPromote() {
        JobPolicy policy = new JobPolicy("factory-001-v1", "opencode", 2, 300, List.of("pom.xml"), 2);
        FactoryJob springJob = jobs.submit(new JobSubmission("req-f8-advisor-1", "core.dashaun.cloud", BASE_1, policy)).job();

        assertThatThrownBy(() -> coordinator.mergeWhenVerified(springJob.id(), 99, BASE_1, Duration.ofMinutes(5)))
                .isInstanceOf(UnsupportedDeliveryStrategyException.class)
                .hasMessageContaining("Advisor Promote");
    }

    private FactoryJob submitSiteJob(String reqId, String baseSha) {
        JobPolicy policy = new JobPolicy("factory-001-v1", "opencode", 2, 300, List.of("hugo.toml"), 3);
        return jobs.submit(new JobSubmission(reqId, "dashaun.com", baseSha, policy)).job();
    }

    private void recordAllSiteChecks(String jobId, int prNumber, String baseSha, String headSha) {
        Instant now = Instant.now();
        for (String check : List.of("hugo-build", "menu-links", "smoke-http")) {
            coordinator.recordCheck(new CheckResult(
                    jobId, "dashaun/dashaun-hugo-src", prNumber, baseSha, headSha, check, true, "passed", now));
        }
    }

    static class StubDeliveryGateway implements DeliveryGateway {

        PrRevision liveRevision = new PrRevision(1, BASE_1, HEAD_1, true);
        String nextMergeSha = MERGE_SHA;
        String nextRevertSha = REVERT_SHA;
        final Map<String, WorkflowRunStatus> runsBySha = new HashMap<>();
        final AtomicBoolean smokePasses = new AtomicBoolean(true);
        final AtomicInteger revertCalls = new AtomicInteger();

        void reset() {
            runsBySha.clear();
            smokePasses.set(true);
            revertCalls.set(0);
        }

        @Override
        public PrRevision fetchPrRevision(String repository, int prNumber) {
            return liveRevision;
        }

        @Override
        public String mergePr(String repository, int prNumber, String expectedHeadSha) {
            return nextMergeSha;
        }

        @Override
        public Optional<WorkflowRunStatus> findWorkflowRun(String repository, String workflowName, String headSha) {
            return Optional.ofNullable(runsBySha.get(headSha));
        }

        @Override
        public SmokeCheckResult runSmokeCheck(String domain, DeliveryRecord delivery) {
            boolean ok = smokePasses.get();
            return new SmokeCheckResult(ok, ok ? 200 : 503,
                    ok ? "All 6 nav links and #twitch-status verified" : "Simulated smoke failure", Instant.now());
        }

        @Override
        public String revertMergedRevision(String repository, String defaultBranch, String mergeCommitSha, String reason) {
            revertCalls.incrementAndGet();
            return nextRevertSha;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubDeliveryConfiguration {

        @Bean
        @Primary
        StubDeliveryGateway stubDeliveryGateway() {
            return new StubDeliveryGateway();
        }
    }
}
