package cloud.dashaun.core.github.internal;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param webhookSecret the secret configured on the GitHub webhook; blank disables the endpoint
 * @param defaultDomain the Chronicle domain for repositories without a mapping
 * @param domains Chronicle domains keyed by {@code owner/repo} or by {@code owner}
 */
@ConfigurationProperties("chronicle.github")
record GitHubWebhookProperties(@DefaultValue("") String webhookSecret,
        @DefaultValue("dashaun.cloud") String defaultDomain, @DefaultValue Map<String, String> domains) {

    String domainFor(String fullName) {
        String owner = fullName.contains("/") ? fullName.substring(0, fullName.indexOf('/')) : fullName;
        return domains.getOrDefault(fullName, domains.getOrDefault(owner, defaultDomain));
    }
}
