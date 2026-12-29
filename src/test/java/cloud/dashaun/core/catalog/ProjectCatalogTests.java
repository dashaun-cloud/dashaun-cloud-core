package cloud.dashaun.core.catalog;

import cloud.dashaun.core.PostgresTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "factory.catalog.projects[0].domain=dashaun.com",
        "factory.catalog.projects[0].repository=dashaun/dashaun-hugo-src",
        "factory.catalog.projects[0].default-branch=main",
        "factory.catalog.projects[0].build-profile=hugo-extended",
        "factory.catalog.projects[0].checks[0]=hugo-build",
        "factory.catalog.projects[0].checks[1]=menu-links",
        "factory.catalog.projects[0].checks[2]=smoke-http",
        "factory.catalog.projects[0].publisher.type=GITHUB_ACTIONS_EXISTING",
        "factory.catalog.projects[0].publisher.target=dashaun/dashaun.github.io",
        "factory.catalog.projects[0].publisher.workflow=build-and-deploy.yml",
        "factory.catalog.projects[0].policy-version=factory-001-v1",
        "factory.catalog.projects[0].enabled=true",
        "factory.catalog.projects[1].domain=paused.dashaun.cloud",
        "factory.catalog.projects[1].repository=dashaun-cloud/paused-site",
        "factory.catalog.projects[1].default-branch=main",
        "factory.catalog.projects[1].build-profile=hugo-extended",
        "factory.catalog.projects[1].checks[0]=hugo-build",
        "factory.catalog.projects[1].publisher.type=CF_DEPLOY_VERIFIED",
        "factory.catalog.projects[1].publisher.target=dashaun-cloud/prod",
        "factory.catalog.projects[1].policy-version=factory-001-v1",
        "factory.catalog.projects[1].enabled=false"
})
@Import(PostgresTestConfiguration.class)
class ProjectCatalogTests {

    @Autowired ProjectCatalog catalog;

    @Test
    void resolvesAllowlistedDomainIgnoringCaseAndTrailingDot() {
        ProjectEntry entry = catalog.requireEnabled("  DASHAUN.COM. ");

        assertThat(entry.domain()).isEqualTo("dashaun.com");
        assertThat(entry.repository()).isEqualTo("dashaun/dashaun-hugo-src");
        assertThat(entry.defaultBranch()).isEqualTo("main");
        assertThat(entry.buildProfile()).isEqualTo("hugo-extended");
        assertThat(entry.checks()).containsExactly("hugo-build", "menu-links", "smoke-http");
        assertThat(entry.publisher().type()).isEqualTo(ProjectEntry.PublisherType.GITHUB_ACTIONS_EXISTING);
        assertThat(entry.publisher().target()).isEqualTo("dashaun/dashaun.github.io");
        assertThat(entry.publisher().workflow()).isEqualTo("build-and-deploy.yml");
        assertThat(entry.policyVersion()).isEqualTo("factory-001-v1");
        assertThat(entry.enabled()).isTrue();
    }

    @Test
    void rejectsUnknownAndDisabledDomains() {
        assertThat(catalog.resolve("unregistered.example")).isEmpty();
        assertThatThrownBy(() -> catalog.requireEnabled("unregistered.example"))
                .isInstanceOf(ProjectNotAllowedException.class)
                .hasMessageContaining("not allowlisted");

        assertThat(catalog.resolve("paused.dashaun.cloud")).isPresent();
        assertThatThrownBy(() -> catalog.requireEnabled("paused.dashaun.cloud"))
                .isInstanceOf(ProjectNotAllowedException.class)
                .hasMessageContaining("disabled");
    }
}
