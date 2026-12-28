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
 Task --> Tau[Tau CLI]
 Tau --> Router[Local inference gateway]
 Task --> Verify[Clean verification task]
 Verify --> Publisher[Trusted publisher on CF]
 Publisher --> Git[GitHub]
 Git --> Delivery[Site publisher or managed Advisor release]
 Delivery --> Chronicle[Chronicle in Core]
 Chronicle --> Editorial[Editorial workflows]
```

| System | Responsibility |
| --- | --- |
| Core | One orchestration JVM. Separate intake, catalog, planning, scheduling, policy, model routing, workspace, verification and workflow modules. Test boundaries with Spring Modulith. |
| PostgreSQL | Mutable job state, leases, checkpoints and durable event publications. Enforce unique request IDs. |
| Chronicle | Immutable sanitized outcomes and domain timelines. Keep detailed artifacts in restricted storage. |
| Cloud Foundry | Stage worker toolchains with buildpacks. Run each checkout, build, review and publication in isolated tasks on Tetsube. |
| Tau and local inference | Edit within a bounded workspace. Select models by measured quality, latency and cost. |
| Advisor Cloud | Own managed Spring upgrades, verification and release tags on its supported x64 host. Keep the Hugo path independent on Tetsube. |
| GitHub | Store code, design, issues, PRs and the cross-repository queue. |
| DevRel workflows | Consume sanitized evidence for articles, demonstrations and Greenroom. Confirm the platform repository before integration. |
| Shared memory | Point agents to the canonical plan and record durable preferences. |

## Interfaces

Expose factory_submit, factory_status, factory_projects, factory_diff, factory_evidence, factory_cancel and factory_history. Return a job ID at submission. Authorize every read and write per project.

Persist RECEIVED → PLANNED → QUEUED → RUNNING → VALIDATING → REVIEWING → MERGING → DEPLOYING → VERIFIED. Record RETRY_PENDING, BLOCKED, CANCELLED, QUARANTINED and ROLLED_BACK explicitly. Reconcile unknown outcomes against Git and CF before retrying.

Each specialist has a prompt, input schema, model policy, tool allowlist, budget and verifier. Start with planner, coder, tester and reviewer. Add scout, security, operator, historian, editor and presenter when their workflows exist.
