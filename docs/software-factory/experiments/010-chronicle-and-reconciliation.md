# Factory 002 F10: sanitized Chronicle outcomes and evidence-backed reconciliation

December 29, 2026 · [Factory 002](../milestones/002-conversational-delivery.md) · F10 (`dashaun-cloud/dashaun-cloud-core#16`)

Factory 002 F10 adds the `FACTORY` Chronicle category and the `reconcile` Spring Modulith module to `dashaun-cloud-core`. Verified and terminal factory outcomes now persist as sanitized Chronicle events with job IDs, revisions, check results, and deployment links, and GitHub Project status reconciles directly from durable PostgreSQL evidence.

## Architecture and data model

- **Chronicle `FACTORY` category (`V9__add_factory_chronicle_category.sql`):** `EventDetails.FactoryOutcomeDetails` records `jobId`, `outcome`, `baseSha`, `headSha`, `mergeCommitSha`, `recoveryCommitSha`, `prNumber`, `prUrl`, `deploymentUrl`, `liveUrl`, `passedChecks`, and `failedChecks` inside `chronicle_events` JSONB, exposed through existing `/api/v1/events?category=FACTORY` and `/api/v1/domains/{domain}/events?category=FACTORY` timelines.
- **Reconciliation module (`cloud.dashaun.core.reconcile`, `V10__create_factory_reconciliation.sql`):** Declares `allowedDependencies = { "chronicle", "catalog", "jobs", "publisher", "delivery" }` and persists durable outcome sequences (`factory_outcome_records`), GitHub Project reconciliation state (`factory_project_reconciliations`), and per-consumer replay checkpoints (`factory_reconcile_checkpoints`). `ModularityTests` verifies all 13 modules.
- **Private-data redaction (`PrivateDataRedactor`):** Sanitizes Chronicle summaries, URLs (stripping query strings), check names, GitHub reconciliation notes, and stale-work summaries by masking private keys, bearer tokens, GitHub token prefixes, credential assignments, email addresses, private and Tailnet IPv4 ranges, internal homelab hostnames, and internal memory markers before persistence or emission.
- **Evidence-backed GitHub status reconciliation:** `FactoryReconciliationService` derives canonical `ProjectStatus` (`BACKLOG`, `READY`, `RUNNING`, `REVIEWING`, `DEPLOYING`, `BLOCKED`, `VERIFIED`) and a SHA-256 evidence digest from durable `jobs`, `publisher`, and `delivery` state. Duplicate events return `NO_OP_DUPLICATE` with zero remote writes. Delayed lower-rank or older events return `IGNORED_OUT_OF_ORDER` without regressing GitHub status. Missed intermediate events and manual remote drift reconcile cleanly in one write through `reconcileFromEvidence`.
- **Stale work reporting and checkpoint replay:** `reportStaleWork` flags expired leases (`LEASE_EXPIRED`), stalled deliveries (`DELIVERY_STALLED`), and idle active jobs (`IDLE_EXCEEDED`) with redacted summaries. `replayOutcomesFromCheckpoint` streams `factory_outcome_records` strictly after the consumer's last acknowledged `seq` and advances the checkpoint after each acknowledged record.

## Verification evidence

All changes landed in sequential pull requests verified by `test.yml` (71 PostgreSQL Testcontainers and Spring Modulith tests), CodeQL, and `advisor-cloud/verify`:

| PR | Merge revision | Scope |
| --- | --- | --- |
| [#38](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/38) | `7a9cceb392c1ecb0144259e6e7c7ab173498143a` | Add `FACTORY` Chronicle category, `FactoryOutcomeDetails`, `V9` migration, and JSON round-trip test. |
| [#39](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/39) | `77c3b23c7b0432303c0e6ff648be2462d9cdeb17` | Add `reconcile` module contracts (`FactoryReconciler`, `ProjectStatus`, `ProjectStatusGateway`) and update `ModularityTests` to 13 modules. |
| [#40](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/40) | `5aeddd76367f31ab997c13edb444b56b663577aa` | Add Flyway `V10__create_factory_reconciliation.sql`, `PrivateDataRedactor`, `ReconcileStore`, and `FactoryReconciliationService`. |
| [#41](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/41) | `2a6f3c87a71f7c6058af6149d897afe5f8428cc7` | Add `FactoryReconciliationTests` (CI run `52617035849`, 71 tests passing). |

Key verified scenarios in `FactoryReconciliationTests`:

- Persists deterministic, idempotent `FACTORY` Chronicle events containing job ID, base/head/merge SHAs, passed checks, PR URL, workflow run URL, and live URL, and reads them back from `GET /api/v1/domains/dashaun.com/events?category=FACTORY`.
- Redacts bearer tokens, `ghs_` tokens, `token=` assignments, emails, private and Tailnet IPs, internal hostnames, and internal memory references before writing Chronicle events or stale-work summaries.
- Reconciles GitHub Project status after missed intermediate events in one write, ignores duplicate and out-of-order delayed `RUNNING`/`REVIEWING` events without regressing `VERIFIED`, and corrects manual remote drift back to `VERIFIED`.
- Reports `LEASE_EXPIRED`, `IDLE_EXCEEDED`, and `DELIVERY_STALLED` work items accurately.
- Replays durable outcomes across a simulated partial consumer failure and resumes strictly after the last acknowledged sequence checkpoint.

## Rollback and cleanup

- All pull request branches were deleted after squash merge and no repository checkout was created on the laptop.
- No production release tag was cut and no Cloud Foundry production environment was modified.
- Reverting the F10 merge commits on `main` removes the `reconcile` module and `FACTORY` category cleanly without modifying existing tables.
