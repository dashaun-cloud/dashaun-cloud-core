package cloud.dashaun.core.publisher.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("factory.publisher.github-app")
record GitHubAppProperties(
        @DefaultValue("https://api.github.com") String apiBaseUrl,
        @Nullable String appId,
        @Nullable Long installationId,
        @Nullable String privateKeyPem) {
}
