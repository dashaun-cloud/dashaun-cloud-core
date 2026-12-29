package cloud.dashaun.core.dtrack.internal;

import java.util.List;

/** The OWASP Dependency-Track v1 portfolio operations the reconciler needs. */
interface DtrackClient {

    /** One project row: the name plus version pair that identifies it. */
    record ProjectVersion(String uuid, String name, String version, boolean active, boolean latest) {

        ProjectVersion withActive(boolean active) {
            return new ProjectVersion(uuid, name, version, active, latest);
        }
    }

    /** All versions of the project with the given name. */
    List<ProjectVersion> versions(String name);

    /** Marks the version inactive so its findings leave the default views. */
    void setInactive(ProjectVersion version);

    /** Marks the version as the latest release of the project. */
    void setLatest(ProjectVersion version);

    /** Clears the latest-release flag from a version that is no longer the project's latest. */
    void clearLatest(ProjectVersion version);

    /** Deletes the version with its components and findings. */
    void delete(ProjectVersion version);
}
