package cloud.dashaun.core.publisher;

import java.util.Map;

public enum TokenScope {
    CHECKOUT_READ_ONLY(Map.of("contents", "read")),
    PR_WRITER(Map.of("contents", "write", "pull_requests", "write"));

    private final Map<String, String> permissions;

    TokenScope(Map<String, String> permissions) {
        this.permissions = permissions;
    }

    public Map<String, String> permissions() {
        return permissions;
    }
}
