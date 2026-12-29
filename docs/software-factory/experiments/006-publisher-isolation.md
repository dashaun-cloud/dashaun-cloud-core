# Isolating publisher credentials and verifying agent patches

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · [Issue 13](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/13)

After [rehearsing the navigation swap](005-nav-swap-rehearsal.md), we implemented the policy verifier, pause controls, and trusted single-PR publishing boundary in `dashaun-cloud-core`, and proved live repository-scoped GitHub App publishing from a separately staged Tetsube worker.

## Core publisher module (`dashaun-cloud-core` PR #26)

Merged to `main` at `b8ee59d5013dcc56be1a33da7abcc0b4899d9d52` after all five CI checks passed (`test` run `52450835780`, `CodeQL` actions and Java/Kotlin, and `advisor-cloud/verify`).

- Added the `publisher` Spring Modulith module (`allowedDependencies = { catalog, jobs }`) and Flyway migration `V6__create_factory_publications.sql` (`factory_pause_state` and `factory_publications`).
- `StrictPatchVerifier` verifies unified diffs against `FactoryJob` policy without executing repository or model code, rejecting unauthorized paths, path traversal, symlinks and gitlinks, stale base or head SHAs, protected branches, unexpected clean-checkout files, and secret patterns without echoing secrets.
- `PauseControl` provides durable global and per-project pause switches in PostgreSQL.
- `RestGitHubAppTokenBroker` signs RS256 GitHub App JWTs, mints single-repository installation tokens (`CHECKOUT_READ_ONLY` or `PR_WRITER`), rejects unallowlisted repositories, and revokes installation tokens via `DELETE /installation/token`.
- `TrustedPrPublisher` enforces one commit and one PR per job with idempotent duplicate retry.

## Separately staged trusted PR writer (`factory-pr-writer`)

We staged `factory-pr-writer` (`60bc763c-34ae-4547-a866-0e974fc63c4b`) in `dashaun-cloud/factory` with `java_buildpack` 5.0.6 (`OpenJDK 25.0.3+11`) only, zero web instances, zero routes, and zero OpenCode or Hugo binaries. The writer calls GitHub's Git Data and Pull Requests REST APIs directly from Java and never executes repository code, Git hooks, or model commands.

We registered private GitHub App `dashaun-factory-writer` (`APP_ID=6444074`, `INSTALLATION_ID=198834912`) with only `Contents: write` and `Pull requests: write` permissions, webhooks disabled, installed only on private fixture repository `dashaun/factory-001-f6-fixture` and `dashaun/dashaun-hugo-src`. The app private key stayed strictly in the local broker (`~/.config/dashaun-factory/github-app.pem`, mode `0600`).

## Live broker and Tetsube verification runs

| Check / Task | V3 state | Elapsed | Observed result |
| --- | --- | ---: | --- |
| Broker read-only mint + revoke | n/a | < 1 s | Minted `contents: read` token for `factory-001-f6-fixture` and revoked (`DELETE /installation/token` HTTP 204). |
| Broker uninstalled repo mint | n/a | < 1 s | Requesting a token for `dashaun.github.io` returned HTTP 422. |
| 1 · `f001-0013-env` | `SUCCEEDED` | 8 s | Verified `ENV_ISOLATED=true`, Java `25.0.3+11-LTS` (`aarch64`), zero inference or deployment env vars. |
| 2 · `f001-0013-publish1` | `SUCCEEDED` | 13 s | Created PR #1 (`f01f9fc96b6436f872b5ef0e5ac77b56d7187179`) on `factory/f6-live-proof`; verified exactly 1 commit and only `hugo.toml` modified. |
| 3 · `f001-0013-retry` | `SUCCEEDED` | 10 s | Duplicate retry returned existing PR #1 and commit `f01f9fc` (`DUPLICATE_RETRY_OK`); confirmed 1 open PR and 1 commit. |
| 4 · `f001-0013-denied` | `SUCCEEDED` | 9 s | Fixture-scoped token received HTTP 404 when querying `dashaun/dashaun-hugo-src`, proving single-repo scoping even across two installed repos. |
| 5 · `f001-0013-protected` | `FAILED` | 8 s | Targeting `main` exited 1 (`POLICY_REJECT reason=PROTECTED_BRANCH`). |
| 6 · `f001-0013-revoked` | `SUCCEEDED` | 7 s | After revoking the writer token (`HTTP 204`), querying `factory-001-f6-fixture` returned HTTP 401 (`REVOKED_TOKEN`). |

## Cleanup and audit

- Closed fixture PR #1 and deleted branch `factory/f6-live-proof` on `dashaun/factory-001-f6-fixture`.
- Confirmed `dashaun/dashaun-hugo-src` `main` HEAD remained untouched at `de9c5435002767433c6fdb8c3098620dbd9af801`.
- Confirmed `factory-pr-writer` retained only `JBP_CONFIG_OPEN_JDK_JRE`, zero service bindings, zero token occurrences in logs, and Diego container destruction for all tasks.
