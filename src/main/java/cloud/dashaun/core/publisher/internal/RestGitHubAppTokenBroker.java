package cloud.dashaun.core.publisher.internal;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.publisher.GitHubAccessDeniedException;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RestGitHubAppTokenBroker implements GitHubAppTokenBroker {

    private final RestClient restClient;
    private final JsonMapper json;
    private final ProjectCatalog catalog;
    private final GitHubAppProperties properties;
    private final Clock clock;

    RestGitHubAppTokenBroker(
            RestClient restClient,
            JsonMapper json,
            ProjectCatalog catalog,
            GitHubAppProperties properties,
            Clock clock) {
        this.restClient = restClient;
        this.json = json;
        this.catalog = catalog;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope) {
        boolean allowlisted = catalog.list().stream()
                .anyMatch(p -> p.enabled() && p.repository().equals(repository));
        if (!allowlisted) {
            throw new GitHubAccessDeniedException(403, "Repository is not allowlisted for token minting: " + repository);
        }
        if (properties.appId() == null || properties.appId().isBlank()
                || properties.privateKeyPem() == null || properties.privateKeyPem().isBlank()) {
            throw new IllegalStateException("GitHub App broker credentials are not configured");
        }

        String repoName = repository.substring(repository.indexOf('/') + 1);
        String appJwt = signAppJwt(properties.appId().trim(), properties.privateKeyPem());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("repositories", List.of(repoName));
        body.put("permissions", scope.permissions());

        try {
            String owner = repository.substring(0, repository.indexOf('/'));
            String installation = restClient.get()
                    .uri("/repos/{owner}/{repo}/installation", owner, repoName)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                    .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                    .retrieve()
                    .body(String.class);
            long installationId = json.readTree(installation).path("id").asLong(0);
            if (installationId <= 0) {
                throw new IllegalStateException("Missing GitHub App installation ID");
            }
            String response = restClient.post()
                    .uri("/app/installations/{installationId}/access_tokens", installationId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                    .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);

            JsonNode root = json.readTree(response);
            String token = root.path("token").asString("");
            String expiresRaw = root.path("expires_at").asString("");
            if (token.isBlank() || expiresRaw.isBlank()) {
                throw new IllegalStateException("GitHub App installation token response missing token or expires_at");
            }
            Map<String, String> granted = new LinkedHashMap<>();
            JsonNode permsNode = root.path("permissions");
            if (permsNode.isObject()) {
                permsNode.properties().forEach(e -> granted.put(e.getKey(), e.getValue().asString("")));
            }
            return new ScopedInstallationToken(token, repository, scope, granted, Instant.parse(expiresRaw));
        } catch (HttpClientErrorException ex) {
            int code = ex.getStatusCode().value();
            if (code == 401 || code == 403 || code == 404 || code == 422) {
                throw new GitHubAccessDeniedException(code,
                        "GitHub App denied installation token for " + repository + " (HTTP " + code + ")");
            }
            throw ex;
        }
    }

    @Override
    public void revokeToken(String token) {
        try {
            restClient.delete()
                    .uri("/installation/token")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 401) {
                return;
            }
            throw ex;
        }
    }

    String signAppJwt(String appId, String pem) {
        try {
            long now = clock.instant().getEpochSecond();
            String headerJson = "{\"alg\":\"RS256\",\"typ\":\"JWT\"}";
            String payloadJson = "{\"iat\":" + (now - 60) + ",\"exp\":" + (now + 540) + ",\"iss\":\"" + appId + "\"}";
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String signingInput = enc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                    + "." + enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            PrivateKey key = parsePrivateKey(pem);
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(key);
            sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signingInput + "." + enc.encodeToString(sig.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign GitHub App JWT", ex);
        }
    }

    private static PrivateKey parsePrivateKey(String pem) throws Exception {
        String normalized = pem.replace("\\n", "\n");
        boolean isPkcs1 = normalized.contains("BEGIN RSA PRIVATE KEY");
        String stripped = normalized
                .replaceAll("-----BEGIN [A-Z ]+-----", "")
                .replaceAll("-----END [A-Z ]+-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(stripped);
        byte[] pkcs8 = isPkcs1 ? wrapPkcs1InPkcs8(der) : der;
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    private static byte[] wrapPkcs1InPkcs8(byte[] pkcs1) {
        byte[] algId = new byte[] {
                0x30, 0x0d,
                0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01,
                0x05, 0x00
        };
        byte[] version = new byte[] { 0x02, 0x01, 0x00 };
        byte[] octet = derWrap((byte) 0x04, pkcs1);
        byte[] inner = concat(version, algId, octet);
        return derWrap((byte) 0x30, inner);
    }

    private static byte[] derWrap(byte tag, byte[] content) {
        byte[] len = derLength(content.length);
        byte[] out = new byte[1 + len.length + content.length];
        out[0] = tag;
        System.arraycopy(len, 0, out, 1, len.length);
        System.arraycopy(content, 0, out, 1 + len.length, content.length);
        return out;
    }

    private static byte[] derLength(int len) {
        if (len < 0x80) {
            return new byte[] { (byte) len };
        }
        if (len <= 0xff) {
            return new byte[] { (byte) 0x81, (byte) len };
        }
        return new byte[] { (byte) 0x82, (byte) (len >> 8), (byte) (len & 0xff) };
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) {
            total += p.length;
        }
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }
}
