package cloud.dashaun.core.publisher;

import java.util.Optional;

public interface PrWriteGateway {

    Optional<String> currentBranchHeadSha(String repository, String branch, ScopedInstallationToken token);

    CreatedPr applySingleCommitAndOpenPr(
            VerifiedPatch verifiedPatch,
            PatchProposal proposal,
            ScopedInstallationToken token);

    record CreatedPr(String commitSha, int prNumber, String prUrl) {
    }
}
