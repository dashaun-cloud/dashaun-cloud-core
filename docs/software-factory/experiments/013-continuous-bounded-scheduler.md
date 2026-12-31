# Factory 003 F13: continuous prioritized review, patching, and bounded improvements

December 31, 2026 · [Factory 003](../milestones/003-continuous-improvement.md) · F13 (`dashaun-cloud/dashaun-cloud-core#18`)

Factory 003 F13 adds the `scheduler` Spring Modulith module to `dashaun-cloud-core` after Core activation (`#49`, PR #53 and PR #54, live on `dashaun-cloud-core.dashaun.dev` as `v0.1.28`). The scheduler runs a durable prioritized queue with strict concurrency, GPU, retry, and per-repository change limits, automatic quarantine, pause controls, and cost/intervention telemetry.

## Architecture and bounds

- **Spring Modulith boundary:** `cloud.dashaun.core.scheduler` declares `allowedDependencies = { "catalog", "jobs", "publisher", "delivery", "dispatch", "reconcile" }`. `ModularityTests` verifies all 15 modules.
- **Schema (`V12__create_factory_scheduler.sql`):**
  - `factory_work_queue` stores prioritized work items (`INCIDENT` rank 100, `SECURITY_PATCH` rank 80, `EXPLICIT_REQUEST` rank 60, `SMALL_IMPROVEMENT` rank 40), explicit `allowed_paths` JSONB, `cve_id`, `gpu_units`, `estimated_cost_usd`, `actual_cost_usd`, `human_intervened`, retry counters, and linked `job_id` / `dispatch_outbox_id`.
  - `factory_repo_quarantine` tracks consecutive failures per repository and quarantines repositories automatically when `quarantineFailureThreshold` is reached.
- **Enforced bounds (`SchedulerProperties`):**
  - Global concurrency (`maxGlobalConcurrency`), per-repository concurrency (`maxPerRepoConcurrency`), GPU unit budget (`maxGpuUnits`), bounded retries (`defaultMaxAttempts`), rolling per-repository accepted change cap (`maxChangesPerRepoPerWindow` over `changeWindow`), and global or per-domain `PauseControl` checks.
  - Reports an idle cycle (`idle = true`) whenever no eligible work remains or scheduling is paused/quarantined.
- **Telemetry (`SchedulerMetrics`):** Tracks `acceptedChanges`, `rolledBackChanges`, `quarantinedItems`, `humanInterventions`, `totalCostUsd`, `costPerAcceptedChangeUsd`, and `interventionRate`.

## Verification evidence

All changes landed in sequential pull requests verified by `test.yml` (79 PostgreSQL, RabbitMQ 4.x Testcontainers, and Spring Modulith tests), CodeQL, and `advisor-cloud/verify`:

| PR | Merge revision | Scope |
| --- | --- | --- |
| [#55](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/55) | `8c6e1983933a27380da01a240d89d7bd598d8005` | Add `scheduler` module public contracts, `SchedulerProperties`, and update `ModularityTests` to 15 modules. |
| [#57](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/57) | `0bd3c02772687baf3fd15333369c8fd705ad26c5` | Add Flyway `V12__create_factory_scheduler.sql`, `SchedulerConfiguration`, `SchedulerStore`, and `ContinuousSchedulerService`. |
| [#59](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/59) | `9563e3c76fb4e1aed901ccb1756bfd757541c063` | Add `ContinuousSchedulerTests` (CI run `52996993532`, 79 tests passing). |

Key verified scenarios in `ContinuousSchedulerTests`:

- **Priority and idle queue:** Empty queue reports `idle=true`; queued items dispatch strictly in `INCIDENT > SECURITY_PATCH > EXPLICIT_REQUEST > SMALL_IMPROVEMENT` order while respecting global concurrency, per-repo concurrency, GPU budget, and rolling changes-per-repository caps.
- **Vulnerability update and verification:** Enqueued `SECURITY_PATCH` (`CVE-2026-4242`), dispatched through `FactoryJobs` and `FactoryDispatcher`, published verified patch, passed SHA-bound checks and smoke test, recorded sanitized `FACTORY` Chronicle outcome, and accepted with cost tracking.
- **Rollback, quarantine, and pause:** Failing smoke test triggered `SiteDeliveryCoordinator.recoverThroughExistingDelivery` (`ROLLED_BACK`); repeated failure exhausted retry limits (`QUARANTINED`) and auto-quarantined the repository; queued incident work was skipped until quarantine was released; global `PauseControl` halted scheduling until resumed.
- **Cost and intervention metrics:** Verified exact `costPerAcceptedChangeUsd` and `interventionRate` across accepted, rolled-back, and quarantined work items.

## Rollback and cleanup

- All temporary pull request branches were deleted after squash merge and zero laptop checkouts were created.
- Advisor Promote retains sole release tagging and verified deployment ownership; reverting the F13 merge commits on `main` removes `scheduler` cleanly without modifying prior tables.
