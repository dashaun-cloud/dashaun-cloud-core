package cloud.dashaun.core.chronicle.internal;

import java.util.List;

import cloud.dashaun.core.chronicle.ProductionState;
import org.springframework.stereotype.Service;

/** The Chronicle's read-only production state view. */
@Service
class ProductionStateQuery implements ProductionState {

    private final ChronicleStore store;

    ProductionStateQuery(ChronicleStore store) {
        this.store = store;
    }

    @Override
    public List<String> repositories() {
        return store.repositories();
    }

    @Override
    public List<ReleasedVersion> releases(String repo) {
        return store.releases(repo);
    }

    @Override
    public List<DeployedVersion> deployments(String repo) {
        return store.deployments(repo);
    }
}
