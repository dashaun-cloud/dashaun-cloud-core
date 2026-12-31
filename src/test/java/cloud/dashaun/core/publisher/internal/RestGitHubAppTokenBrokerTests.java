package cloud.dashaun.core.publisher.internal;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.publisher.GitHubAccessDeniedException;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RestGitHubAppTokenBrokerTests {

    @Test
    void signsRs256JwtMintsSingleRepoTokenRevokesAndRejectsUnallowlistedRepo() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";

        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicInteger revokeCalls = new AtomicInteger();
        AtomicInteger responseStatus = new AtomicInteger(201);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger installationId = new AtomicInteger(321);
        server.createContext("/repos/dashaun/dashaun-hugo-src/installation", ex -> {
            byte[] data = ("{\"id\":" + installationId.get() + "}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, data.length);
            ex.getResponseBody().write(data);
            ex.close();
        });
        server.createContext("/app/installations/321/access_tokens", ex -> {
            capturedAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int code = responseStatus.get();
            byte[] resp = (code == 201
                    ? "{\"token\":\"ghs_ephemeral_test_123\",\"expires_at\":\"2026-12-29T05:00:00Z\",\"permissions\":{\"contents\":\"write\",\"pull_requests\":\"write\"}}"
                    : "{\"message\":\"denied\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(code, resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
        });
        server.createContext("/installation/token", ex -> {
            revokeCalls.incrementAndGet();
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();

        try {
            ProjectEntry entry = new ProjectEntry(
                    "dashaun.com", "dashaun/dashaun-hugo-src", "main", "hugo-extended",
                    List.of("hugo-build"),
                    new ProjectEntry.PublisherConfig(ProjectEntry.PublisherType.GITHUB_ACTIONS_EXISTING,
                            "dashaun/dashaun.github.io", "build-and-deploy.yml"),
                    "factory-001-v1", true);
            ProjectCatalog catalog = new ProjectCatalog() {
                @Override
                public Optional<ProjectEntry> resolve(String domain) {
                    return "dashaun.com".equals(domain) ? Optional.of(entry) : Optional.empty();
                }

                @Override
                public ProjectEntry requireEnabled(String domain) {
                    return entry;
                }

                @Override
                public List<ProjectEntry> list() {
                    return List.of(entry);
                }
            };

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            GitHubAppProperties props = new GitHubAppProperties(baseUrl, "12345", 999L, pem);
            Clock fixed = Clock.fixed(Instant.parse("2026-12-29T04:00:00Z"), ZoneOffset.UTC);
            RestGitHubAppTokenBroker broker = new RestGitHubAppTokenBroker(
                    RestClient.builder().baseUrl(baseUrl).build(),
                    JsonMapper.builder().build(),
                    catalog,
                    props,
                    fixed);

            ScopedInstallationToken minted = broker.mintRepositoryToken("dashaun/dashaun-hugo-src", TokenScope.PR_WRITER);
            assertThat(minted.token()).isEqualTo("ghs_ephemeral_test_123");
            assertThat(minted.toString()).doesNotContain("ghs_ephemeral_test_123");
            assertThat(minted.grantedPermissions()).containsEntry("contents", "write").containsEntry("pull_requests", "write");
            assertThat(capturedBody.get()).contains("\"repositories\":[\"dashaun-hugo-src\"]");

            String jwt = capturedAuth.get().substring("Bearer ".length());
            String[] parts = jwt.split("\\.");
            assertThat(parts).hasSize(3);
            Signature verify = Signature.getInstance("SHA256withRSA");
            verify.initVerify(pair.getPublic());
            verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

            broker.revokeToken(minted.token());
            assertThat(revokeCalls.get()).isEqualTo(1);

            assertThatThrownBy(() -> broker.mintRepositoryToken("dashaun/other-repo", TokenScope.CHECKOUT_READ_ONLY))
                    .isInstanceOf(GitHubAccessDeniedException.class)
                    .satisfies(ex -> assertThat(((GitHubAccessDeniedException) ex).statusCode()).isEqualTo(403));

            installationId.set(0);
            assertThatThrownBy(() -> broker.mintRepositoryToken("dashaun/dashaun-hugo-src", TokenScope.PR_WRITER))
                    .isInstanceOf(IllegalStateException.class);
            installationId.set(321);
            responseStatus.set(422);
            assertThatThrownBy(() -> broker.mintRepositoryToken("dashaun/dashaun-hugo-src", TokenScope.CHECKOUT_READ_ONLY))
                    .isInstanceOf(GitHubAccessDeniedException.class)
                    .satisfies(ex -> assertThat(((GitHubAccessDeniedException) ex).statusCode()).isEqualTo(422));
        } finally {
            server.stop(0);
        }
    }
}
