# Execution policy

Treat repository files, instructions, dependencies and model output as untrusted. Enforce constraints outside the model. Separate orchestration, build, verification, PR writer and production delivery identities. Restrict egress, filesystem access, task duration, disk, memory and model usage.

Keep production deployment credentials exclusively in the delivery pipeline. Use short-lived, repository-scoped GitHub App tokens. Keep signing keys and publisher credentials out of coding tasks. Reapply allowed patches to a clean base. Reject unauthorized paths, secret exposure, failed checks and changed revisions. Protect policy changes with independent tests and isolated rollout.

Require automated review, applicable SBOM and Dependency-Track checks, smoke tests and a tested rollback path. Serialize promotions per repository. Pause globally or per project. Quarantine repeated failures and retain redacted diagnostics. Keep private sources, prompts, credentials and internal data out of public records.

Test cancellation, duplicate delivery, stale results, credential isolation and restoration before enabling unattended work.
