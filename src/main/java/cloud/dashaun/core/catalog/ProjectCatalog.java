package cloud.dashaun.core.catalog;

import java.util.List;
import java.util.Optional;

public interface ProjectCatalog {

    Optional<ProjectEntry> resolve(String domain);

    ProjectEntry requireEnabled(String domain);

    List<ProjectEntry> list();
}
