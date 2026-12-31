# Target architecture

```mermaid
flowchart TD
 Client[Chat clients] --> API[Authenticated MCP and HTTP]
 API --> Core[Core Spring Modulith]
 Core --> DB[(PostgreSQL)]
 Core --> Dispatch[Task dispatcher]
 Core -. later .-> Broker[RabbitMQ]
 Broker --> Dispatch
 Dispatch --> Task[Disposable CF task]
 Task --> ACP[Spring AI ACP Harness Client] --> Editor[OpenCode]
 Editor --> Router[Local inference gateway]
 Task --> Verify[Clean verification task]
 Verify --> Publisher[Trusted PR writer on CF]
 Publisher --> Git[GitHub]
 Git --> Actions[GitHub Actions delivery]
 Actions --> Chronicle[Chronicle in Core]
 Chronicle --> Editorial[Editorial workflows]
```

| System | Responsibility |
| --- | --- |
| Core | One Spring Boot 4.2.1.1 orchestration JVM. Implemented Spring Modulith modules include `chronicle`, `catalog`, `jobs`, `publisher`, `delivery`, `intake`, `reconcile`, `dispatch`, `scheduler`, `security`, `agents`, `chaos`, `identity`, `github`, and `dtrack`, all verified by `ModularityTests`. |
| PostgreSQL | Mutable job state, leases, transition history, pause controls, publication records, SHA-bound PR checks, repository merge locks, delivery tracking, and durable event publications. Enforce unique request IDs. |
| Chronicle | Immutable sanitized outcomes and domain timelines. Keep detailed artifacts in restricted storage. |
| Cloud Foundry | Stage checksummed ARM64 worker toolchains with buildpacks (`opencode_supply_arm64`, `hugo_supply_arm64`, `java_buildpack`). Isolate worker runtimes in per-runtime spaces (`opencode`, `codex`, and future `goose`, `tau`) with dedicated dispatchers, while keeping `factory` for coordination, probes, and the isolated `factory-pr-writer` app. |
| OpenCode and local inference | Edit within a bounded workspace over ACP using authenticated local AgentGateway tokens (`factoryacp`). Select models by measured quality, latency and cost. |
| Advisor Cloud | Own managed Spring upgrades, verification and release tags (`CF_DEPLOY_VERIFIED`) on its supported x64 host. Keep site publishing in GitHub Actions. |
| GitHub | Store code, design, issues, PRs, the cross-repository queue, and the public `dashaun-factory-writer` GitHub App. Resolve the installation for each enabled repository and limit each token to that repository. |
| DevRel workflows | Consume sanitized evidence for articles, demonstrations and Greenroom. Confirm the platform repository before integration. |
| dashaun-cloud/.github | Maintain versioned reusable verification and delivery workflows. Site repositories own thin callers and deployment configuration. |
| Shared memory | Point agents to the canonical plan and record durable preferences. |

## Interfaces

Expose `factory_submit`, `factory_status`, `factory_projects`, `factory_diff`, `factory_evidence`, `factory_cancel` and `factory_history` over authenticated HTTP (`/api/v1/factory/**`) and Streamable HTTP MCP (`POST /mcp`). Return a job ID at submission. Authorize every read and write per project.

Persist `RECEIVED` -> `PLANNED` -> `QUEUED` -> `RUNNING` -> `VALIDATING` -> `REVIEWING` -> `MERGING` -> `DEPLOYING` -> `VERIFIED`. Record `RETRY_PENDING`, `BLOCKED`, `CANCELLED`, `QUARANTINED` and `ROLLED_BACK` explicitly. Reconcile unknown outcomes against Git and CF before retrying.

Each specialist has a prompt, input schema, model policy, tool allowlist, budget and verifier. Start with planner, coder, tester and reviewer. Add scout, security, operator, historian, editor and presenter when their workflows exist.
