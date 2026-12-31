package cloud.dashaun.core;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

import static org.assertj.core.api.Assertions.assertThat;

class ModularityTests {

    @Test
    void verifiesBoundariesAndDocumentsAllModules() {
        var modules = ApplicationModules.of(DashaunCloudCoreApplication.class);
        modules.verify();
        assertThat(modules.stream().map(module -> module.getIdentifier().toString()))
                .containsExactlyInAnyOrder("chronicle", "security", "agents", "chaos", "identity", "github", "dtrack", "catalog", "jobs", "publisher", "delivery", "intake", "reconcile", "dispatch", "scheduler");
        new Documenter(modules).writeDocumentation();
    }
}
