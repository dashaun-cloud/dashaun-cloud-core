# Factory 003 · Continuous improvement

## Objective and exit test

Operate a bounded queue continuously. Demonstrate automatic recovery and an idle queue when no eligible work remains.

Follow the [architecture](../architecture.md), [security policy](../security.md) and [agent procedure](../README.md).

### F11 · [Define verification handoff for explicitly registered projects](https://github.com/dashaun-cloud/advisor-cloud/issues/42)

Depends on F8.

Keep the x64 Advisor runtime in place. Define a tested external verification result contract for allowlisted repositories. Reject unknown repositories and stale revisions. Preserve existing release ownership. Do not enable new personal repositories by default.

Verified on December 30, 2026 in [experiment 012](../experiments/012-advisor-verification-handoff.md) through `dashaun-cloud/advisor-cloud` pull requests #50 and #51 (CodeQL and live x64 `advisor-cloud/verify`).

### F12 · [Dispatch bounded specialist work through RabbitMQ](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/17)

Depends on F9, F10.

Prove outbox delivery, deduplication, dead-letter handling, retry limits and replay after worker loss. Check broker isolation before reuse. Demonstrate direct dispatch fallback without duplicate work.

Verified on December 29, 2026 in [experiment 011](../experiments/011-rabbitmq-specialist-dispatch.md) through pull requests #43 through #46 (76 PostgreSQL, RabbitMQ 4.x Testcontainers, and Modulith tests, CodeQL, and `advisor-cloud/verify`).

### Core bootstrap

[Issue #49](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/49) tracks the prerequisite for F13.
[PR #50](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/50) merged as `9abf8446`.
[Deployment 52904620742](https://github.com/dashaun-cloud/dashaun-cloud-core/actions/runs/52904620742) shipped v0.1.24.
The production release label matched the run and health returned `UP`.
The release defines `core.dashaun.cloud` with `enabled: false` and preserves the Hugo entry.

- The Codex dispatcher sees only its worker space. Production lookup returned resource not found.
- On Tetsube, `core-java-native` uses cflinuxfs4 ARM64, Git from the Hugo supply buildpack, Java 25 and Maven.
  The amd64 trial timed out during dependency resolution.
- Tasks `f003-0049-arm` and `f003-0049-recheck` passed Modulith and token broker tests on the baseline and candidate.
  [CI](https://github.com/dashaun-cloud/dashaun-cloud-core/actions/runs/52901282735) passed all 76 tests, including PostgreSQL and RabbitMQ.
- The writer resolves the installation for the allowlisted repository. A test token listed only Core.
  GitHub denied a cross-account request. The isolated writer compared three file hashes and checked both revisions.
  Task `f003-0049-publish2` opened one PR. The dispatcher revoked the temporary tokens and cleared the writer environment.
- Advisor verifies same-repository PRs from `dashaun-factory-writer[bot]` on Core through a separate verification run.
  The fleet author list stays unchanged. CodeQL and Cloud Foundry verification passed on `16f9c404`.

#### Activation checks

1. Use an isolated configuration with a Core-only caller. Verify that disabled Core rejects work.
2. Enable Core in that configuration. Check authenticated resolution and denial for unauthorized callers and repositories.
3. Submit an already satisfied request and replay its ID. Verify one job, no PR and no release.
4. Pause intake and restore the prior catalog. Confirm Core rejects work again and the existing entry is unchanged.
5. Attach job IDs, revisions, cleanup and rollback evidence to #49 before proposing production activation through the verified pipeline.

Completed on December 31, 2026: PR #53 (`7ae7222855eef901a2af211f56040da0997d4d26`, CI run `52991611316`) verified disabled rejection, authenticated Core-only resolution, unauthorized caller and repository denials, no-op submission and replay (one job, zero PRs, zero deliveries), pause rejection, and catalog rollback preserving `dashaun.com`. Core registration is now enabled on `main` (`core.dashaun.cloud`, `CF_DEPLOY_VERIFIED` via `deploy.yml`); rollback sets `factory.catalog.projects[1].enabled` back to `false` or reverts the activation merge commit.

### F13 · [Schedule continuous review, patching and small improvements](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/18)

Depends on F11, F12 and [Core bootstrap #49](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/49).

Prioritize incidents, patches and explicit requests. Bound concurrency, GPU usage, retries and changes per repository. Test a vulnerability update, verification, rollback, quarantine and pause. Track cost per accepted change and intervention rate.

Verified on December 31, 2026 in [experiment 013](../experiments/013-continuous-bounded-scheduler.md) through pull requests #55, #57, and #59 (CI run `52996993532`, 79 PostgreSQL, RabbitMQ 4.x Testcontainers, and Modulith tests, CodeQL, and `advisor-cloud/verify`).

## Recovery and evidence

Stop scheduling, isolate failed messages and restore the previous healthy release. Attach job IDs, test results, cleanup evidence and relevant revisions to the issues. Record a demonstration of continuous improvement for the community.

## Independent delivery improvement

[F15 · Reusable Hugo verification and deployment](https://github.com/dashaun-cloud/.github/issues/6) belongs to Factory 003. Test the shared workflows with a sample caller. Adopt them in a separate change after parity and rollback tests. Factory 001 can ship through the existing GitHub Actions workflow without waiting for F15. Production site publishing switched from Hugo to JBake (`dashaun/jbake-src`) on December 29, 2026; confirm whether F15 should be retargeted to JBake or retired.
