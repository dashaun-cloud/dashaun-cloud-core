package cloud.dashaun.core.publisher.internal;

import java.time.Clock;
import java.util.Optional;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.PatchProposal;
import cloud.dashaun.core.publisher.PrWriteGateway;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.VerifiedPatch;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GitHubAppProperties.class)
class PublisherConfiguration {

    @Bean
    @ConditionalOnMissingBean
    GitHubAppTokenBroker gitHubAppTokenBroker(
            ProjectCatalog catalog,
            GitHubAppProperties properties,
            JsonMapper json,
            Clock clock) {
        RestClient client = RestClient.builder().baseUrl(properties.apiBaseUrl()).build();
        return new RestGitHubAppTokenBroker(client, json, catalog, properties, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    PrWriteGateway defaultPrWriteGateway() {
        return new PrWriteGateway() {
            @Override
            public Optional<String> currentBranchHeadSha(
                    String repository, String branch, ScopedInstallationToken token) {
                throw new UnsupportedOperationException("PR write gateway is handled by the isolated writer worker");
            }

            @Override
            public CreatedPr applySingleCommitAndOpenPr(
                    VerifiedPatch verifiedPatch, PatchProposal proposal, ScopedInstallationToken token) {
                throw new UnsupportedOperationException("PR write gateway is handled by the isolated writer worker");
            }
        };
    }
}
