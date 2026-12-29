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
 Git --> Bind independent checks to the base and head SHAs. Retest after branch movement. Observe the existing GitHub Actions run for the merged revision. Test stale results and a failed smoke check. Recover through the existing delivery path. Keep production credentials out of Tetsube development tasks.[GitHub Actions delivery]
 Bind independent checks to the base and head SHAs. Retest after branch movement. Observe the existing GitHub Actions run for the merged revision. Test stale results and a failed smoke check. Recover through the existing delivery path. Keep production credentials out of Tetsube development tasks. --> Chronicle[Chronicle in Core]
 Chronicle --> Editorial[Editorial workflows]
```

| System | Responsibility |
| --- | --- |
| Core | One orchestration JVM. Separate intake, catalog, planning, scheduling, policy, model routing, workspace, verification and workflow modules. Test boundaries with Spring Modulith. |
| PostgreSQL | Mutable job state, leases, checkpoints and durable event publications. Enforce unique request IDs. |
| Chronicle | Immutable sanitized outcomes and domain timelines. Keep detailed artifacts in restricted storage. |
| Cloud Foundry | Stage worker toolchains with buildpacks. Run development checkouts, builds, reviews and PR creation in isolated tasks on Tetsube. |
| OpenCode and local inference | Edit within a bounded workspace. Select models by measured quality, latency and cost. |
| Advisor Cloud | Own managed Spring upgrades, verification and release tags on its supported x64 host. Keep site publishing in GitHub Actions. |
| GitHub | Store code, design, issues, PRs and the cross-repository queue. |
| DevRel workflows | Consume sanitized evidence for articles, demonstrations and Greenroom. Confirm the platform repository before integration. |
| dashaun-cloud/.github | Maintain versioned reusable verification and delivery workflows. Site repositories own thin callers and deployment configuration. |
| Shared memory | Point agents to the canonical plan and record durable preferences. |

## Interfaces

Expose factory_submit, factory_status, factory_projects, factory_diff, factory_evidence, factory_cancel and factory_history. Return a job ID at submission. Authorize every read and write per project.

Persist RECEIVED → PLANNED → QUEUED → RUNNING → VALIDATING → REVIEWING → MERGING → DEPLOYING → VERIFIED. Record RETRY_PENDING, BLOCKED, CANCELLED, QUARANTINED and ROLLED_BACK explicitly. Reconcile unknown outcomes against Git and CF before retrying.

Each specialist has a prompt, input schema, model policy, tool allowlist, budget and verifier. Start with planner, coder, tester and reviewer. Add scout, security, operator, historian, editor and presenter when their workflows exist.
