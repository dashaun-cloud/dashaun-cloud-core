package cloud.dashaun.core.github.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;

/** Checks the {@code X-Hub-Signature-256} header GitHub sends with every delivery. */
final class GitHubSignature {

    private static final String PREFIX = "sha256=";

    private final byte @Nullable [] secret;

    GitHubSignature(String secret) {
        this.secret = secret.isBlank() ? null : secret.getBytes(StandardCharsets.UTF_8);
    }

    boolean matches(byte[] body, @Nullable String header) {
        if (secret == null || header == null || !header.startsWith(PREFIX)) {
            return false;
        }
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(body)).getBytes(StandardCharsets.US_ASCII);
            byte[] supplied = header.substring(PREFIX.length()).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, supplied);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable", ex);
        }
    }
}
