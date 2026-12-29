package cloud.dashaun.core.publisher;

import cloud.dashaun.core.jobs.FactoryJob;
import org.jspecify.annotations.Nullable;

public interface PatchVerifier {

    VerifiedPatch verify(FactoryJob job, PatchProposal proposal, @Nullable String liveHeadSha);
}
