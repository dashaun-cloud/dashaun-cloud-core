package cloud.dashaun.core.catalog;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

public record ProjectEntry(
        String domain,
        String repository,
        String defaultBranch,
        String buildProfile,
        List<String> checks,
        PublisherConfig publisher,
        String policyVersion,
        boolean enabled) {

    private static final Pattern REPO_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");

    public ProjectEntry {
        domain = normalizeDomain(domain);
        if (domain.isBlank()) {
            throw new IllegalArgumentException("Project domain must not be blank");
        }
        if (repository == null || !REPO_PATTERN.matcher(repository.trim()).matches()) {
            throw new IllegalArgumentException("Repository must use owner/name format: " + repository);
        }
        repository = repository.trim();
        if (defaultBranch == null || defaultBranch.isBlank()) {
            throw new IllegalArgumentException("Default branch must not be blank");
        }
        defaultBranch = defaultBranch.trim();
        if (buildProfile == null || buildProfile.isBlank()) {
            throw new IllegalArgumentException("Build profile must not be blank");
        }
        buildProfile = buildProfile.trim();
        Objects.requireNonNull(checks, "Checks must not be null");
        if (checks.isEmpty() || checks.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw new IllegalArgumentException("Checks must contain at least one non-blank check name");
        }
        checks = checks.stream().map(String::trim).toList();
        Objects.requireNonNull(publisher, "Publisher must not be null");
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("Policy version must not be blank");
        }
        policyVersion = policyVersion.trim();
    }

    public static String normalizeDomain(@Nullable String domain) {
        if (domain == null) {
            return "";
        }
        String normalized = domain.trim().toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    public record PublisherConfig(PublisherType type, String target, @Nullable String workflow) {

        public PublisherConfig {
            Objects.requireNonNull(type, "Publisher type must not be null");
            if (target == null || target.isBlank()) {
                throw new IllegalArgumentException("Publisher target must not be blank");
            }
            target = target.trim();
            if (workflow != null) {
                workflow = workflow.isBlank() ? null : workflow.trim();
            }
        }
    }

    public enum PublisherType {
        GITHUB_ACTIONS_EXISTING,
        GITHUB_ACTIONS_REUSABLE,
        CF_DEPLOY_VERIFIED
    }
}
