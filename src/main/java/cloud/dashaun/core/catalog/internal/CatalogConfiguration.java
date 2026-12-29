package cloud.dashaun.core.catalog.internal;

import java.util.List;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CatalogProperties.class)
class CatalogConfiguration {

    @Bean
    ProjectCatalog projectCatalog(CatalogProperties properties) {
        List<ProjectEntry> entries = properties.projects().stream()
                .map(spec -> new ProjectEntry(
                        spec.domain(),
                        spec.repository(),
                        spec.defaultBranch(),
                        spec.buildProfile(),
                        spec.checks(),
                        new ProjectEntry.PublisherConfig(
                                spec.publisher().type(),
                                spec.publisher().target(),
                                spec.publisher().workflow()),
                        spec.policyVersion(),
                        spec.enabled()))
                .toList();
        return new AllowlistProjectCatalog(entries);
    }
}
