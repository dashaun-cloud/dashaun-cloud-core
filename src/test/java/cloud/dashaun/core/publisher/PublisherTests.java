package cloud.dashaun.core.publisher;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import cloud.dashaun.core.PostgresTestConfiguration;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobPolicy;
import cloud.dashaun.core.jobs.JobSubmission;
import cloud.dashaun.core.publisher.PatchVerificationException.Reason;
import com.sun.net.httpserver.HttpServer;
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

@SpringBootTest
@Import({ PostgresTestConfiguration.class, PublisherTests.StubGatewayConfiguration.class })
class PublisherTests {

    private static final String BASE_SHA = "de9c5435002767433c6fdb8c3098620dbd9af801";
    private static final String COMMIT_SHA = "1111111111111111111111111111111111111111";

    private static final String VALID_DIFF = """
            diff --git a/hugo.toml b/hugo.toml
            index 1111111..2222222 100644
            --- a/hugo.toml
            +++ b/hugo.toml
            @@ -146,5 +146,5 @@
             [[menu.main]]
                 name = "Work"
            -    weight = 2
            +    weight = 3
                 url = "/work/"
             [[menu.main]]
                 name = "Posts"
            -    weight = 3
            +    weight = 2
                 url = "/posts/"
            """;

    @Autowired FactoryJobs jobs;
    @Autowired PatchVerifier verifier;
    @Autowired PauseControl pauseControl;
    @Autowired TrustedPrPublisher publisher;
    @Autowired StubGateway stubGateway;
    @Autowired StubBroker stubBroker;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void reset() {
        pauseControl.resumeGlobal();
        pauseControl.resumeDomain("dashaun.com");
        stubGateway.reset();
        stubBroker.reset();
        jdbc.sql("DELETE FROM factory_publications").update();
        jdbc.sql("DELETE FROM factory_pause_state").update();
        jdbc.sql("DELETE FROM factory_job_transitions").update();
        jdbc.sql("DELETE FROM factory_jobs").update();
    }

    @Test
    void rejectsUnauthorizedPathTraversalStaleBaseStaleHeadProtectedBranchUnexpectedFilesAndSecretLeakage() {
        FactoryJob job = submitJob("req-f6-guard-1");

        // Valid diff passes
        VerifiedPatch ok = verifier.verify(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml")), null);
        assertThat(ok.modifiedPaths()).containsExactly("hugo.toml");

        // Unauthorized path
        String badPathDiff = """
                diff --git a/.github/workflows/build-and-deploy.yml b/.github/workflows/build-and-deploy.yml
                --- a/.github/workflows/build-and-deploy.yml
                +++ b/.github/workflows/build-and-deploy.yml
                @@ -1 +1 @@
                -name: a
                +name: b
                """;
        assertReject(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, badPathDiff, Set.of(".github/workflows/build-and-deploy.yml")), null, Reason.UNAUTHORIZED_PATH);

        // Path traversal
        String traversalDiff = """
                diff --git a/../secret.txt b/../secret.txt
                --- a/../secret.txt
                +++ b/../secret.txt
                @@ -1 +1 @@
                -a
                +b
                """;
        assertReject(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, traversalDiff, Set.of("../secret.txt")), null, Reason.PATH_TRAVERSAL);

        // Symlink mode
        String symlinkDiff = """
                diff --git a/hugo.toml b/hugo.toml
                new file mode 120000
                --- /dev/null
                +++ b/hugo.toml
                @@ -0,0 +1 @@
                +/etc/passwd
                """;
        assertReject(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, symlinkDiff, Set.of("hugo.toml")), null, Reason.UNSUPPORTED_FILE_MODE);

        // Stale base SHA
        assertReject(job, proposal(job.id(), "factory/f6-1", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null, VALID_DIFF, Set.of("hugo.toml")), null, Reason.STALE_BASE);

        // Stale head SHA
        assertReject(job, proposal(job.id(), "factory/f6-1", BASE_SHA, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", VALID_DIFF, Set.of("hugo.toml")),
                "cccccccccccccccccccccccccccccccccccccccc", Reason.STALE_HEAD);

        // Protected branch
        assertReject(job, proposal(job.id(), "main", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml")), null, Reason.PROTECTED_BRANCH);

        // Unexpected extra file in clean checkout
        assertReject(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml", "README.md")), null, Reason.UNEXPECTED_FILES);

        // Secret leakage (must not echo the secret value in the exception message)
        String fakeSecret = "ghp_1234567890abcdefghijklmnopQRSTUV";
        String secretDiff = """
                diff --git a/hugo.toml b/hugo.toml
                --- a/hugo.toml
                +++ b/hugo.toml
                @@ -1 +1 @@
                -title = "DaShaun"
                +title = "%s"
                """.formatted(fakeSecret);
        assertThatThrownBy(() -> verifier.verify(job, proposal(job.id(), "factory/f6-1", BASE_SHA, null, secretDiff, Set.of("hugo.toml")), null))
                .isInstanceOf(PatchVerificationException.class)
                .satisfies(ex -> {
                    assertThat(((PatchVerificationException) ex).reason()).isEqualTo(Reason.SECRET_LEAKAGE);
                    assertThat(ex.getMessage()).doesNotContain(fakeSecret);
                });
    }

    @Test
    void enforcesGlobalAndPerProjectPauseSwitch() {
        FactoryJob job = submitJob("req-f6-pause-1");
        PatchProposal prop = proposal(job.id(), "factory/f6-pause", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"));

        pauseControl.pauseGlobal("maintenance window");
        assertThat(pauseControl.isPaused("dashaun.com")).isTrue();
        assertThatThrownBy(() -> publisher.publish(prop))
                .isInstanceOf(PublisherPausedException.class)
                .hasMessageContaining("maintenance window");
        assertThat(stubGateway.calls.get()).isZero();

        pauseControl.resumeGlobal();
        pauseControl.pauseDomain("DASHAUN.COM.", "site freeze");
        assertThat(pauseControl.isPaused("dashaun.com")).isTrue();
        assertThat(pauseControl.isPaused("other.example")).isFalse();
        assertThatThrownBy(() -> publisher.publish(prop))
                .isInstanceOf(PublisherPausedException.class)
                .hasMessageContaining("site freeze");

        pauseControl.resumeDomain("dashaun.com");
        PublicationRecord pub = publisher.publish(prop);
        assertThat(pub.status()).isEqualTo(PublicationRecord.Status.PUBLISHED);
        assertThat(stubGateway.calls.get()).isEqualTo(1);
    }

    @Test
    void publishesOneCommitAndOnePrPerJobAndDeduplicatesRetriesAndRevokesToken() {
        FactoryJob job = submitJob("req-f6-idem-1");
        PatchProposal prop = proposal(job.id(), "factory/f6-idem", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"));

        PublicationRecord first = publisher.publish(prop);
        PublicationRecord retry = publisher.publish(prop);

        assertThat(first.status()).isEqualTo(PublicationRecord.Status.PUBLISHED);
        assertThat(first.commitSha()).isEqualTo(COMMIT_SHA);
        assertThat(first.prNumber()).isEqualTo(42);
        assertThat(retry).isEqualTo(first);
        assertThat(stubGateway.calls.get()).isEqualTo(1);
        assertThat(stubBroker.revokedCount.get()).isEqualTo(1);
    }

    @Test
    void handlesRevokedTokenAndDeniedOtherRepositoryInBroker() {
        FactoryJob job = submitJob("req-f6-denied-1");
        PatchProposal prop = proposal(job.id(), "factory/f6-denied", BASE_SHA, null, VALID_DIFF, Set.of("hugo.toml"));

        stubBroker.failStatus.set(401);
        assertThatThrownBy(() -> publisher.publish(prop))
                .isInstanceOf(GitHubAccessDeniedException.class)
                .satisfies(ex -> assertThat(((GitHubAccessDeniedException) ex).statusCode()).isEqualTo(401));
        assertThat(stubGateway.calls.get()).isZero();

        stubBroker.failStatus.set(403);
        assertThatThrownBy(() -> publisher.publish(prop))
                .isInstanceOf(GitHubAccessDeniedException.class)
                .satisfies(ex -> assertThat(((GitHubAccessDeniedException) ex).statusCode()).isEqualTo(403));
        assertThat(stubGateway.calls.get()).isZero();
    }

    private void assertReject(FactoryJob job, PatchProposal prop, String liveHead, Reason expected) {
        assertThatThrownBy(() -> verifier.verify(job, prop, liveHead))
                .isInstanceOf(PatchVerificationException.class)
                .satisfies(ex -> assertThat(((PatchVerificationException) ex).reason()).isEqualTo(expected));
    }

    private FactoryJob submitJob(String requestId) {
        JobPolicy policy = new JobPolicy("factory-001-v1", "opencode", 2, 300, List.of("hugo.toml"), 3);
        return jobs.submit(new JobSubmission(requestId, "dashaun.com", BASE_SHA, policy)).job();
    }

    private static PatchProposal proposal(String jobId, String branch, String baseSha, String headSha,
            String diff, Set<String> files) {
        return new PatchProposal(jobId, branch, baseSha, headSha, diff, files,
                "Swap Posts before Work", "Move Posts before Work in navigation", "Automated verification passed.");
    }

    static class StubBroker implements GitHubAppTokenBroker {

        final AtomicInteger revokedCount = new AtomicInteger();
        final AtomicReference<Integer> failStatus = new AtomicReference<>();

        void reset() {
            revokedCount.set(0);
            failStatus.set(null);
        }

        @Override
        public ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope) {
            Integer fail = failStatus.get();
            if (fail != null) {
                throw new GitHubAccessDeniedException(fail, "Simulated GitHub denial " + fail);
            }
            return new ScopedInstallationToken("ghs_fixture_token", repository, scope,
                    scope.permissions(), Instant.now().plusSeconds(3600));
        }

        @Override
        public void revokeToken(String token) {
            revokedCount.incrementAndGet();
        }
    }

    static class StubGateway implements PrWriteGateway {

        final AtomicInteger calls = new AtomicInteger();

        void reset() {
            calls.set(0);
        }

        @Override
        public Optional<String> currentBranchHeadSha(String repository, String branch, ScopedInstallationToken token) {
            return Optional.empty();
        }

        @Override
        public CreatedPr applySingleCommitAndOpenPr(
                VerifiedPatch verifiedPatch, PatchProposal proposal, ScopedInstallationToken token) {
            calls.incrementAndGet();
            return new CreatedPr(COMMIT_SHA, 42, "https://github.com/" + verifiedPatch.repository() + "/pull/42");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubGatewayConfiguration {

        @Bean
        @Primary
        StubBroker stubBroker() {
            return new StubBroker();
        }

        @Bean
        @Primary
        StubGateway stubGateway() {
            return new StubGateway();
        }
    }
}
