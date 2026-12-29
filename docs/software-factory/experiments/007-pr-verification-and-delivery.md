# Binding PR verification to both SHAs and tracking existing site delivery

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · [Issue 14](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/14)

After [isolating publisher credentials](006-publisher-isolation.md), we implemented the site-specific PR verification and delivery tracking contract in `dashaun-cloud-core` ([PR #28](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/28)) and verified live read-only observation against `dashaun/dashaun-hugo-src` and `https://dashaun.com/`.

## Implemented delivery contract (`cloud.dashaun.core.delivery`)

- **Flyway `V7__create_factory_deliveries.sql`:** Adds `factory_pr_checks` (unique on `job_id, base_sha, head_sha, check_name`), `factory_repository_merge_locks` (primary key on `repository`), and `factory_deliveries` (tracking verified SHAs, merge commit, previous healthy SHA, workflow run ID/URL/conclusion, smoke result, and recovery commit/run).
- **SHA-bound verification:** `SiteDeliveryCoordinator` requires every catalog check (`hugo-build`, `menu-links`, `smoke-http`) to pass for the exact live `(base_sha, head_sha)` pair. Moving either `base` or `head` invalidates earlier checks (`StaleVerificationException`) and forces retesting before merge.
- **Serialized merges:** Acquires a PostgreSQL per-repository merge lock before merging and holds it until either post-deploy smoke verification succeeds (`VERIFIED`) or recovery completes (`ROLLED_BACK`). Concurrent merges for the same repository fail with `MergeSerializationException`.
- **Existing GitHub Actions observation and recovery:** Matches the existing `Build and Deploy` workflow run strictly to `merge_commit_sha` (rejecting stale workflow runs pointing at earlier SHAs). On a failed smoke check, marks `SMOKE_FAILED`, reverts the merged commit on `main` so the existing GitHub Actions workflow republishes the previous healthy artifact without placing production deployment credentials in Tetsube tasks, verifies the recovery workflow run and smoke check, and transitions to `ROLLED_BACK`.
- **Advisor Promote boundary:** `HugoSiteDeliveryStrategy` handles `GITHUB_ACTIONS_EXISTING` sites and rejects `CF_DEPLOY_VERIFIED` projects so managed Spring release tags stay owned by Advisor Promote.

## Verification evidence

- **Automated CI (`dashaun-cloud-core` PR #28):** GitHub Actions `test` run `52458657418` and `CodeQL` passed on Java 25 and PostgreSQL 17 Testcontainers, covering `ModularityTests` (all 11 modules), base/head movement stale-result rejection, retest acceptance, repository merge serialization, stale workflow run rejection, failed smoke check, revert-based recovery through the existing delivery path, and the Advisor Promote strategy boundary.
- **Live read-only observation (no production change):**
  - Queried `dashaun/dashaun-hugo-src` `main` HEAD (`de9c5435002767433c6fdb8c3098620dbd9af801`) and matched completed `Build and Deploy` run `52189763977` (`status=completed`, `conclusion=success`).
  - Executed Java 25 + Jsoup `1.24.1` smoke probe (`LiveSiteSmokeCheck`) against `https://dashaun.com/`: received HTTP `200`, verified `#header-navigation-list` (`About, Work, Posts, Book, Events, Javagrunt`), all six public `href`s, `li#twitch-status`, and the `TwitchMenuStatus` script.
