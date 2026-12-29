# Factory 001 · Remote Hugo change

## Objective and exit test

Move Posts before Work on dashaun.com with development on Tetsube and publication through existing GitHub Actions. Verify About, Posts, Work, Book, Events, Javagrunt. Preserve every destination.

Follow the [architecture](../architecture.md), [security policy](../security.md) and [agent procedure](../README.md).

### F1 · [Prove disposable Cloud Foundry task execution on Tetsube](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/10)

Depends on no previous item.

Run a harmless staged task in an isolated factory space. Record CPU architecture, stack, buildpacks, quotas, V3 task status and cleanup. Test GitHub and model endpoint connectivity without exposing credentials. Demonstrate cancellation.

First prove Java lifecycle and isolation. Then stage native OpenCode. See the [field notes](../experiments/001-opencode-acp.md).

### F16 · [OpenCode ACP and scoped inference](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/21)

Depends on F1. Use a blank workspace and a dedicated inference identity. Verify exact file contents and cleanup before introducing private source. F5 is a later comparison outside the critical path. See the [inference notes](../experiments/002-acp-inference.md).

### F17 · [Scope unattended CF dispatch to the factory space](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/22)

Depends on F1. Provision a dedicated runtime space (`opencode`) and a space-scoped dispatcher identity with zero production or admin rights. Verify scoped staging, simultaneous tasks, cancellation, rotation, UAA revocation behavior and immediate Cloud Controller role cutoff. See the [scoped dispatch notes](../experiments/003-scoped-cf-dispatch.md).

### F2 · [Define the project catalog and durable job contract](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/11)

Depends on no previous item.

Resolve a domain to an allowlisted repository, build profile, checks and publisher. Persist request ID, base SHA, attempt, policy and state in PostgreSQL. Test duplicate submissions, restart and cancellation. Implemented in [PR #23](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/23) (`fa352f49`).

### F3 · [Stage a buildpack worker and prove a remote Hugo baseline](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/12)

Depends on F1, F2.

Package Java, Git, Hugo Extended and Dart Sass for the target CPU with verified checksums. Clone with submodules in a fresh CF task. Run the existing build twice. Verify isolation, cleanup and a failed build. See the [Hugo worker baseline notes](../experiments/004-hugo-worker-baseline.md).

### F4 · Rehearse the navigation swap and test rendered output

Depends on F3.

Rehearse the isolated menu edit and verify all links and dynamic navigation behavior. See the [navigation swap rehearsal notes](../experiments/005-nav-swap-rehearsal.md).

### F5 · [Verify unattended one-shot coding in a disposable workspace](https://github.com/dashaun/tau-agent/issues/1)

Depends on F3.

Keep Tau a CLI. Exercise a local model with a bounded prompt, restricted tools, timeouts, exit codes, cancellation and checkpoint recovery. Prove no publisher credentials are available. Document supported behavior and add tests for missing controls.

### F6 · [Isolate publisher credentials and verify agent patches](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/13)

Depends on F2, F3.

Rerun validation on a clean checkout. Reject unauthorized paths, stale base or head, secret leakage and unexpected files. Test a short-lived repository-scoped publisher, one commit and one PR per job. Exercise the pause switch. See the [publisher isolation notes](../experiments/006-publisher-isolation.md).

### F7 · Deliver the requested menu through existing GitHub Actions

Depends on F4, F6, F8, F16, F17.

Run OpenCode over ACP on Tetsube, independently validate the menu, commit and open the PR there. Merge only after automated checks. Keep build-and-deploy.yml publishing to dashaun/dashaun.github.io. Verify all six links and Twitch behavior on production. Attach the workflow run, revisions and recovery evidence. See the [Factory 001 live delivery notes](../experiments/008-factory-001-live-delivery.md).

### F8 · [Verify the PR and track the existing site deployment](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/14)

Depends on F6.

Implement a site-specific strategy with independent checks tied to both SHAs. Serialize merges, retest after branch movement and restore the previous artifact on smoke failure. Keep managed release tags with Advisor Promote. Test a simulated stale result. See the [PR verification and delivery notes](../experiments/007-pr-verification-and-delivery.md).

## Recovery and evidence

Restore the previous site artifact and revert the source change after a failed smoke test. Attach job IDs, test results, cleanup evidence and relevant revisions to the issues. Record a demonstration of remote hugo change for the community.
