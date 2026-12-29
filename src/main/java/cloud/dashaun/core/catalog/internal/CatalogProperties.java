package cloud.dashaun.core.catalog.internal;

import java.util.List;

import cloud.dashaun.core.catalog.ProjectEntry.PublisherType;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("factory.catalog")
record CatalogProperties(@Nullable List<ProjectSpec> projects) {

    CatalogProperties {
        projects = projects == null ? List.of() : List.copyOf(projects);
    }

    record ProjectSpec(
            String domain,
            String repository,
            @DefaultValue("main") String defaultBranch,
            String buildProfile,
            @Nullable List<String> checks,
            PublisherSpec publisher,
            @DefaultValue("factory-001-v1") String policyVersion,
            @DefaultValue("true") boolean enabled) {

        ProjectSpec {
            checks = checks == null ? List.of() : List.copyOf(checks);
        }
    }

    record PublisherSpec(PublisherType type, String target, @Nullable String workflow) {
    }
}
