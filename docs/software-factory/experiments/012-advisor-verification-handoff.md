# Factory 003 F11: Advisor Cloud external verification handoff contract

December 30, 2026 · [Factory 003](../milestones/003-continuous-improvement.md) · F11 (`dashaun-cloud/advisor-cloud#42`)

Factory 003 F11 adds an opt-in external verification handoff contract (`cloud.dashaun.advisor.handoff`) to `dashaun-cloud/advisor-cloud` while keeping the x64 Advisor runtime on `kintsugi`, existing Advisor Promote release ownership, and default repository scope unchanged.

## Contract and policy guarantees

- **x64 runtime preserved:** No changes were made to `compose.yaml`, `buildpack/`, `bin/build-image`, `.github/workflows/release.yml`, or `.github/workflows/deploy.yml`.
- **Fail-closed, zero personal repos enabled by default:** `advisor-cloud.handoff.enabled` defaults to `false`, `advisor-cloud.handoff.api-token` defaults to empty, and `advisor-cloud.handoff.projects` defaults to `[]`. No personal repositories (such as `dashaun/jbake-src`) are enabled unless explicitly registered.
- **Versioned handoff schema (`v1`):** `ExternalVerificationResult` requires `schemaVersion="v1"`, `jobId`, `owner/name` repository, positive `pullRequestNumber`, 40-char hex `baseSha` and `headSha`, `verifier`, `releaseOwner` (`ADVISOR_PROMOTE` or `EXTERNAL`), `verifiedAt`, and non-empty `Verdict.Stage` list.
- **Allowlist, stale-revision, and ownership checks:**
  - `GET /api/v1/handoff/projects` and `GET /api/v1/handoff/verifications/{owner}/{repo}/{prNumber}` and `POST /api/v1/handoff/verifications` require constant-time `Authorization: Bearer` or `X-Advisor-Handoff-Token` (`401` when disabled or invalid).
  - Unregistered or disabled repositories are rejected with HTTP `403`.
  - Closed pull requests, fork pull requests, moved target `baseSha`, or moved PR `headSha` are rejected with HTTP `409` after checking live pull request metadata via `HandoffRevisionChecker` (`PullRequestApi`).
  - Release ownership mismatches (`ADVISOR_PROMOTE` vs `EXTERNAL`) are rejected with HTTP `409`, preserving Advisor Promote's exclusive release tagging for managed Spring repositories without expanding it to externally published sites.
  - Accepted receipts persist atomically via `StateFiles` under `<data>/state/handoff/<owner>/<repo>/pr-<number>.json` and deduplicate exact repeats (`201 Created` -> `200 OK`).

## Verification evidence

Both pull requests on `dashaun-cloud/advisor-cloud` passed CodeQL and live x64 `advisor-cloud/verify` on `kintsugi` (Maven build/unit tests, Cloud Foundry test deploy, Maven verify lifecycle including Spring Modulith boundary check, and HTTP health probe):

| PR | Merge revision | Scope |
| --- | --- | --- |
| [`advisor-cloud#50`](https://github.com/dashaun-cloud/advisor-cloud/pull/50) | `7bf8c1f18401dd4164a0701402e3535f94b196e9` | Add `cloud.dashaun.advisor.handoff` contract, service, controller, and disabled empty defaults in `application.yml`. |
| [`advisor-cloud#51`](https://github.com/dashaun-cloud/advisor-cloud/pull/51) | `a139dab4b571d00378e13cb1775f4a8d87a77282` | Add `VerificationHandoffServiceTest`, `VerificationHandoffHttpTest`, and `README.md` documentation (`Closes #42`). |

## Rollback and cleanup

- Both temporary pull request branches were deleted after squash merge and zero laptop checkouts were created.
- Advisor Promote remains the sole release tagger for `dashaun-cloud/advisor-cloud`; no manual `v*` tag was pushed.
- Reverting `a139dab4` and `7bf8c1f1` on `dashaun-cloud/advisor-cloud` `main` removes the opt-in `handoff` package cleanly without affecting existing loop, verify, or promote jobs.
