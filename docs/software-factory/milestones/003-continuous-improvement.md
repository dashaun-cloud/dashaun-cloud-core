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

### F13 · [Schedule continuous review, patching and small improvements](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/18)

Depends on F11, F12.

Prioritize incidents, patches and explicit requests. Bound concurrency, GPU usage, retries and changes per repository. Test a vulnerability update, verification, rollback, quarantine and pause. Track cost per accepted change and intervention rate.

## Recovery and evidence

Stop scheduling, isolate failed messages and restore the previous healthy release. Attach job IDs, test results, cleanup evidence and relevant revisions to the issues. Record a demonstration of continuous improvement for the community.

## Independent delivery improvement

[F15 · Reusable Hugo verification and deployment](https://github.com/dashaun-cloud/.github/issues/6) belongs to Factory 003. Test the shared workflows with a sample caller. Adopt them in a separate change after parity and rollback tests. Factory 001 can ship through the existing GitHub Actions workflow without waiting for F15. Production site publishing switched from Hugo to JBake (`dashaun/jbake-src`) on December 29, 2026; confirm whether F15 should be retargeted to JBake or retired.
