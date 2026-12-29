package cloud.dashaun.core.publisher;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

public record PatchProposal(
        String jobId,
        String targetBranch,
        String currentBaseSha,
        @Nullable String expectedHeadSha,
        String unifiedDiff,
        Set<String> workspaceChangedFiles,
        String commitMessage,
        String prTitle,
        String prBody) {

    private static final Pattern SHA_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

    public PatchProposal {
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank");
        }
        jobId = jobId.trim();
        if (targetBranch == null || targetBranch.isBlank()) {
            throw new IllegalArgumentException("targetBranch must not be blank");
        }
        targetBranch = targetBranch.trim();
        if (currentBaseSha == null || !SHA_PATTERN.matcher(currentBaseSha.trim().toLowerCase(Locale.ROOT)).matches()) {
            throw new IllegalArgumentException("currentBaseSha must be a 40-char hex SHA");
        }
        currentBaseSha = currentBaseSha.trim().toLowerCase(Locale.ROOT);
        if (expectedHeadSha != null) {
            String norm = expectedHeadSha.trim().toLowerCase(Locale.ROOT);
            if (!SHA_PATTERN.matcher(norm).matches()) {
                throw new IllegalArgumentException("expectedHeadSha must be a 40-char hex SHA when present");
            }
            expectedHeadSha = norm;
        }
        Objects.requireNonNull(unifiedDiff, "unifiedDiff must not be null");
        workspaceChangedFiles = workspaceChangedFiles == null ? Set.of() : Set.copyOf(workspaceChangedFiles);
        if (commitMessage == null || commitMessage.isBlank()) {
            throw new IllegalArgumentException("commitMessage must not be blank");
        }
        commitMessage = commitMessage.trim();
        if (prTitle == null || prTitle.isBlank()) {
            throw new IllegalArgumentException("prTitle must not be blank");
        }
        prTitle = prTitle.trim();
        prBody = prBody == null ? "" : prBody.trim();
    }

    public List<String> sortedWorkspaceFiles() {
        return workspaceChangedFiles.stream().sorted().toList();
    }
}
