package cloud.dashaun.core.delivery;

import org.jspecify.annotations.Nullable;

public record WorkflowRunStatus(
        long runId,
        String workflowName,
        String headSha,
        String status,
        @Nullable String conclusion,
        String htmlUrl) {

    public boolean isCompletedSuccess() {
        return "completed".equalsIgnoreCase(status) && "success".equalsIgnoreCase(conclusion);
    }

    public boolean isCompletedFailure() {
        return "completed".equalsIgnoreCase(status) && !"success".equalsIgnoreCase(conclusion);
    }
}
