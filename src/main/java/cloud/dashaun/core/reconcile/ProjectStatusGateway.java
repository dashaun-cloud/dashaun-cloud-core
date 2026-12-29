package cloud.dashaun.core.reconcile;

public interface ProjectStatusGateway {

    ProjectStatus currentStatus(String projectItemId);

    void updateStatus(String projectItemId, ProjectStatus status, String sanitizedEvidenceNote);
}
