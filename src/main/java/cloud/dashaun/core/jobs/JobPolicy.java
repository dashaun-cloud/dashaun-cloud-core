package cloud.dashaun.core.jobs;

import java.util.List;

import org.jspecify.annotations.Nullable;

public record JobPolicy(
        String policyVersion,
        String runtimeSpace,
        int maxAttempts,
        int timeoutSeconds,
        List<String> allowedPaths,
        @Nullable Integer maxTasks) {

    public JobPolicy {
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("Policy version must not be blank");
        }
        policyVersion = policyVersion.trim();
        if (runtimeSpace == null || runtimeSpace.isBlank()) {
            throw new IllegalArgumentException("Runtime space must not be blank");
        }
        runtimeSpace = runtimeSpace.trim();
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("timeoutSeconds must be at least 1");
        }
        allowedPaths = allowedPaths == null ? List.of() : allowedPaths.stream().map(String::trim).toList();
        if (allowedPaths.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("allowedPaths must not contain blank entries");
        }
        if (maxTasks != null && maxTasks < 1) {
            throw new IllegalArgumentException("maxTasks must be at least 1 when set");
        }
    }
}
