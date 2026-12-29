package cloud.dashaun.core.publisher;

import java.util.List;

public record VerifiedPatch(
        String jobId,
        String repository,
        String baseSha,
        String targetBranch,
        List<String> modifiedPaths,
        String unifiedDiff) {

    public VerifiedPatch {
        modifiedPaths = List.copyOf(modifiedPaths);
    }
}
