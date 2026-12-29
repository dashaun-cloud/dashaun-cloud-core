# Factory 002 · Conversational delivery

## Objective and exit test

Submit a job from one client and verify it from another after restart. Reconcile GitHub with durable evidence.

Follow the [architecture](../architecture.md), [security policy](../security.md) and [agent procedure](../README.md).

### F9 · [Expose submit, status and evidence through API and MCP](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/15)

Depends on F7.

Authenticate callers. Implement submit, status, projects, diff, evidence, cancel and history. Submit from one client, disconnect, recover from another and verify one job and one delivery. Exercise a no-op repeat.

Verified on December 29, 2026 in [experiment 009](../experiments/009-conversational-api-mcp.md) through pull requests #32 through #36 (65 PostgreSQL Testcontainers and Modulith tests, CodeQL, and `advisor-cloud/verify`).

### F10 · [Record verified outcomes and reconcile project status](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/16)

Depends on F8.

Persist sanitized Chronicle events with job, revisions, checks and deployment links. Reconcile GitHub status from evidence. Test duplicate, missed and out-of-order events. Report stale work and redact private data.

Verified on December 29, 2026 in [experiment 010](../experiments/010-chronicle-and-reconciliation.md) through pull requests #38 through #41 (71 PostgreSQL Testcontainers and Modulith tests, CodeQL, and `advisor-cloud/verify`).

## Recovery and evidence

Pause intake and replay durable events from the last acknowledged checkpoint. Attach job IDs, test results, cleanup evidence and relevant revisions to the issues. Record a demonstration of conversational delivery for the community.
