# DaShaun Software Factory

Give a conversational client a change request. Let Cloud Foundry execute it while the laptop is offline. Return a verified result, recovery evidence and a story that another developer can reproduce.

Start with the [roadmap](roadmap.md) and the [private project](https://github.com/users/dashaun/projects/4). The first two independent assignments are [task execution](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/10) and [job contracts](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/11).

## Agent operating procedure

1. Read the target repository instructions and [security policy](security.md). Select an unblocked Ready issue by priority.
2. Claim the issue, set Agent and Running, then record the job ID and base revision. Check for another active claim first.
3. Follow the [change workflow](workflows/software-change.md). Use Reviewing during independent checks and Deploying during rollout.
4. On failure, record the failing check and retry condition. Use Blocked for work that needs intervention.
5. Attach sanitized evidence and mark Verified only after the issue criteria pass. Close the issue and check dependent work.
6. Move eligible successors from Backlog to Ready after all dependencies pass. Reopen on regression and link the recovery job.

## Maintenance

The implementing agent updates issues and project fields at each transition until F10 automates reconciliation. Each week, check stale claims, failed jobs, dependencies, missing evidence and story candidates. Review the roadmap after each milestone. Change architecture and decision records in the same PR as a design change. Keep live status in GitHub Projects.

Read the [vision](vision.md), [architecture](architecture.md) and [decision records](decisions/). This directory describes the target design. Issues track implementation.

[ADR 0005](decisions/0005-centralized-delivery.md) defines the boundary between Tetsube development and GitHub Actions delivery.
