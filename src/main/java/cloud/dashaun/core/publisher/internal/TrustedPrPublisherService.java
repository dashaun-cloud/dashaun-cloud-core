package cloud.dashaun.core.publisher.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import cloud.dashaun.core.catalog.ProjectCatalog;
import cloud.dashaun.core.jobs.FactoryJob;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.publisher.GitHubAppTokenBroker;
import cloud.dashaun.core.publisher.PatchProposal;
import cloud.dashaun.core.publisher.PatchVerifier;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.publisher.PrWriteGateway;
import cloud.dashaun.core.publisher.PublicationRecord;
import cloud.dashaun.core.publisher.PublicationRecord.Status;
import cloud.dashaun.core.publisher.PublisherPausedException;
import cloud.dashaun.core.publisher.ScopedInstallationToken;
import cloud.dashaun.core.publisher.TokenScope;
import cloud.dashaun.core.publisher.TrustedPrPublisher;
import cloud.dashaun.core.publisher.VerifiedPatch;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TrustedPrPublisherService implements TrustedPrPublisher {

    private final FactoryJobs jobs;
    private final ProjectCatalog catalog;
    private final PauseControl pauseControl;
    private final PatchVerifier patchVerifier;
    private final GitHubAppTokenBroker tokenBroker;
    private final PrWriteGateway writeGateway;
    private final PublicationStore store;
    private final Clock clock;

    TrustedPrPublisherService(
            FactoryJobs jobs,
            ProjectCatalog catalog,
            PauseControl pauseControl,
            PatchVerifier patchVerifier,
            GitHubAppTokenBroker tokenBroker,
            PrWriteGateway writeGateway,
            PublicationStore store,
            Clock clock) {
        this.jobs = jobs;
        this.catalog = catalog;
        this.pauseControl = pauseControl;
        this.patchVerifier = patchVerifier;
        this.tokenBroker = tokenBroker;
        this.writeGateway = writeGateway;
        this.store = store;
        this.clock = clock;
    }

    @Override
    @Transactional
    public PublicationRecord publish(PatchProposal proposal) {
        FactoryJob job = jobs.findById(proposal.jobId())
                .orElseThrow(() -> new JobNotFoundException(proposal.jobId()));

        Optional<String> pauseReason = pauseControl.pauseReason(job.domain());
        if (pauseReason.isPresent()) {
            throw new PublisherPausedException("Publishing is paused for " + job.domain() + ": " + pauseReason.get());
        }

        // Enforce allowlist and per-project enabled status from catalog
        catalog.requireEnabled(job.domain());

        // Idempotent duplicate retry: if already PUBLISHED for this job, return existing single commit/PR
        Optional<PublicationRecord> existing = store.findByJobIdForUpdate(job.id());
        if (existing.isPresent() && existing.get().status() == Status.PUBLISHED) {
            return existing.get();
        }

        ScopedInstallationToken token = tokenBroker.mintRepositoryToken(job.repository(), TokenScope.PR_WRITER);
        try {
            String liveHead = writeGateway.currentBranchHeadSha(job.repository(), proposal.targetBranch(), token)
                    .orElse(null);
            VerifiedPatch verified = patchVerifier.verify(job, proposal, liveHead);

            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            PublicationRecord pending = new PublicationRecord(
                    job.id(),
                    job.repository(),
                    job.baseSha(),
                    proposal.targetBranch(),
                    null,
                    null,
                    null,
                    Status.PENDING,
                    null,
                    now,
                    now);
            store.insertPending(pending);

            PrWriteGateway.CreatedPr created = writeGateway.applySingleCommitAndOpenPr(verified, proposal, token);
            Instant doneAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
            PublicationRecord published = new PublicationRecord(
                    job.id(),
                    job.repository(),
                    job.baseSha(),
                    proposal.targetBranch(),
                    created.commitSha(),
                    created.prNumber(),
                    created.prUrl(),
                    Status.PUBLISHED,
                    null,
                    existing.map(PublicationRecord::createdAt).orElse(now),
                    doneAt);
            store.update(published);
            return published;
        } finally {
            tokenBroker.revokeToken(token.token());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PublicationRecord> findByJobId(String jobId) {
        return store.findByJobId(jobId);
    }
}
