# Factory 002 F9: authenticated HTTP API and MCP intake

December 29, 2026 · [Factory 002](../milestones/002-conversational-delivery.md) · F9 (`dashaun-cloud/dashaun-cloud-core#15`)

Factory 002 F9 adds the `intake` Spring Modulith module to `dashaun-cloud-core` so chat clients and automation callers can submit jobs, inspect status, read redacted diffs and durable evidence, cancel work, and query job history over both HTTP REST and Streamable HTTP MCP.

## Architecture and protocol choices

- **Spring Modulith boundary:** `cloud.dashaun.core.intake` declares `allowedDependencies = { "catalog", "jobs", "publisher", "delivery" }` and persists intake metadata in `factory_job_intake` (Flyway `V8__create_factory_intake.sql`). `ModularityTests` verifies all 12 modules.
- **Native Spring WebMVC MCP (`POST /mcp`):** Implementing JSON-RPC 2.0 Streamable HTTP (`protocolVersion: 2025-03-26`) directly on Spring WebMVC with Jackson 3 (`JsonMapper`) avoided introducing Jackson 2 or Spring AI starter bean collisions on Spring Boot 4.2.1.1 and kept the SBOM dependency surface unchanged.
- **Fail-closed authentication and per-project authorization:** `CallerAuthenticator` checks `Authorization: Bearer <token>` or `X-Factory-Token` against `factory.api.callers` using constant-time `MessageDigest.isEqual` without short-circuiting. When no callers are configured, all requests return HTTP `401 Unauthorized` with `WWW-Authenticate: Bearer realm="factory"`. Every read and write checks `FactoryCaller.canRead(domain)` or `FactoryCaller.canWrite(domain)` and rejects unauthorized domains with HTTP `403 Forbidden` (and JSON-RPC error `-32003` over MCP).
- **Idempotent submission and no-op repeat handling:** Exact `requestId` retries return the existing job with `created=false, noOp=true`. A new `requestId` with the same normalized `(domain, baseSha, instruction)` SHA-256 fingerprint returns the existing active or `VERIFIED` job as a no-op repeat without creating a second job or a second delivery. Cancelled, quarantined, or rolled-back jobs do not block a fresh retry with a new `requestId`.
- **Secret redaction in diffs:** `FactoryIntakeService.recordDiff` replaces lines matching bearer tokens, GitHub token prefixes, private key headers, or `password`/`secret`/`api_key`/`token` assignments with `[REDACTED]` before persisting or serving `factory_diff`.

## Exposed operations

| Operation / MCP tool | HTTP endpoint | Required permission |
| --- | --- | --- |
| `factory_projects` | `GET /api/v1/factory/projects` | Authenticated (filtered to readable domains) |
| `factory_submit` | `POST /api/v1/factory/jobs` | Write on target `domain` |
| `factory_status` | `GET /api/v1/factory/jobs/{jobId}` | Read on job `domain` |
| `factory_diff` | `GET /api/v1/factory/jobs/{jobId}/diff` | Read on job `domain` |
| `factory_evidence` | `GET /api/v1/factory/jobs/{jobId}/evidence` | Read on job `domain` |
| `factory_cancel` | `POST /api/v1/factory/jobs/{jobId}/cancel` | Write on job `domain` |
| `factory_history` | `GET /api/v1/factory/jobs` | Read on requested `domain` (or filtered to readable domains) |

## Verification evidence

All changes landed in small sequential pull requests verified by `test.yml` (65 PostgreSQL Testcontainers and Modulith tests), CodeQL, and `advisor-cloud/verify`:

| PR | Merge revision | Scope |
| --- | --- | --- |
| [#32](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/32) | `28231e6a23ad99ca89129cec33b253ad326b685b` | Add `FactoryJobs.findRecent(domain, limit)` for job history queries. |
| [#33](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/33) | `d345fe8050b2c4cb2f10d5086d44c78355942596` | Add `intake` module contracts, `FactoryApiProperties`, and update `ModularityTests` to 12 modules. |
| [#34](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/34) | `e06fccdd59e86c2f4c79a7daa59b2becace6b3de` | Add Flyway `V8__create_factory_intake.sql`, `CallerAuthenticator`, `IntakeStore`, and `FactoryIntakeService`. |
| [#35](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/35) | `07cdf37696725f080b6ba0a7f3a94df0409c3db6` | Add `FactoryHttpController`, `FactoryMcpController`, and `FactoryIntakeExceptionHandler`. |
| [#36](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/36) | `7e6599e2b1e199f4ee16ba780ec11c850679834f` | Add `FactoryIntakeApiAndMcpTests` and `FactoryIntakeRestartRecoveryTests` (CI run `52610609873`, 65 tests passing). |

Key verified scenarios in `FactoryIntakeApiAndMcpTests` and `FactoryIntakeRestartRecoveryTests`:

- Unauthenticated and invalid-token requests fail with HTTP `401` on both `/api/v1/factory/**` and `/mcp`.
- Read-only callers and callers scoped to another project receive HTTP `403` (and MCP `-32003`) on unauthorized reads, writes, cancels, and domain-filtered history queries, while unfiltered `factory_projects` and `factory_history` return only authorized domains.
- Client A submits a job over MCP (`POST /mcp`), completes publication, check recording, merge, and smoke verification, disconnects, and the Spring Boot server shuts down cleanly.
- A fresh Spring Boot context starts against the same PostgreSQL instance; Client B connects with a separate token over HTTP and MCP, recovers full status, diff, evidence, and history, exercises both duplicate-`requestId` and semantic no-op repeats, and PostgreSQL holds exactly 1 job, 1 publication, and 1 delivery.

## Rollback and cleanup

- No production release tag was cut and no Cloud Foundry production environment was modified.
- All temporary pull request branches were deleted upon squash merge and no repository checkout was created on the laptop.
- Reverting the F9 merge commits on `main` removes the `intake` module without affecting existing `chronicle`, `catalog`, `jobs`, `publisher`, or `delivery` tables.
