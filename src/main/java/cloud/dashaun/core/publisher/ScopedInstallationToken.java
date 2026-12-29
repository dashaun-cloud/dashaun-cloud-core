package cloud.dashaun.core.publisher;

import java.time.Instant;
import java.util.Map;

public record ScopedInstallationToken(
        String token,
        String repository,
        TokenScope scope,
        Map<String, String> grantedPermissions,
        Instant expiresAt) {

    public ScopedInstallationToken {
        grantedPermissions = Map.copyOf(grantedPermissions);
    }

    @Override
    public String toString() {
        return "ScopedInstallationToken[repository=" + repository
                + ", scope=" + scope
                + ", grantedPermissions=" + grantedPermissions
                + ", expiresAt=" + expiresAt + "]";
    }
}
