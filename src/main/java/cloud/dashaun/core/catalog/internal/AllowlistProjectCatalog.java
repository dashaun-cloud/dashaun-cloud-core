package cloud.dashaun.core.catalog.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.catalog.ProjectEntry;
import cloud.dashaun.core.catalog.ProjectNotAllowedException;

class AllowlistProjectCatalog implements ProjectCatalog {

    private final Map<String, ProjectEntry> byDomain;

    AllowlistProjectCatalog(List<ProjectEntry> entries) {
        var index = new LinkedHashMap<String, ProjectEntry>();
        for (ProjectEntry entry : entries) {
            if (index.put(entry.domain(), entry) != null) {
                throw new IllegalArgumentException("Duplicate catalog domain: " + entry.domain());
            }
        }
        this.byDomain = Map.copyOf(index);
    }

    @Override
    public Optional<ProjectEntry> resolve(String domain) {
        String normalized = ProjectEntry.normalizeDomain(domain);
        if (normalized.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byDomain.get(normalized));
    }

    @Override
    public ProjectEntry requireEnabled(String domain) {
        ProjectEntry entry = resolve(domain)
                .orElseThrow(() -> new ProjectNotAllowedException("Domain is not allowlisted: " + domain));
        if (!entry.enabled()) {
            throw new ProjectNotAllowedException("Domain is currently disabled: " + entry.domain());
        }
        return entry;
    }

    @Override
    public List<ProjectEntry> list() {
        return List.copyOf(byDomain.values());
    }
}
