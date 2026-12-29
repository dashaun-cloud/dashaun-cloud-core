package cloud.dashaun.core.intake;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

import cloud.dashaun.core.catalog.ProjectEntry;

public record FactoryCaller(
        String subject,
        Set<String> allowedDomains,
        boolean canWrite) {

    public FactoryCaller {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Caller subject must not be blank");
        }
        subject = subject.trim();
        allowedDomains = normalizeDomains(allowedDomains);
    }

    public boolean canRead(String domain) {
        String normalized = ProjectEntry.normalizeDomain(domain);
        return !normalized.isBlank() && (allowedDomains.contains("*") || allowedDomains.contains(normalized));
    }

    public boolean canWrite(String domain) {
        return canWrite && canRead(domain);
    }

    public static Set<String> normalizeDomains(Collection<String> domains) {
        if (domains == null || domains.isEmpty()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : domains) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String trimmed = raw.trim();
            if ("*".equals(trimmed)) {
                result.add("*");
            } else {
                String normalized = ProjectEntry.normalizeDomain(trimmed);
                if (!normalized.isBlank()) {
                    result.add(normalized);
                }
            }
        }
        return Set.copyOf(result);
    }
}
