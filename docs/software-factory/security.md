# Execution policy

Treat repository files, instructions, dependencies and model output as untrusted. Enforce constraints outside the model. Separate orchestration, build, verification, PR writer and production delivery identities. Restrict egress, filesystem access, task duration, disk, memory and model usage.

Isolate Cloud Foundry worker runtimes into separate spaces under `dashaun-cloud` (`opencode`, and future `codex`, `goose` and `tau`), keeping `factory` for coordination and probes. Assign each runtime space a dedicated dispatcher account with only `organization_user` and `space_developer` in that space, and keep dispatcher credentials outside worker droplets, environment variables, task commands and logs. Because Cloud Controller validates UAA `cf` RS256 JWTs locally until expiry (1200 seconds on Tetsube), incident revocation must delete the Cloud Controller space role first for immediate cutoff, then rotate or deactivate the UAA account and revoke UAA tokens to block refresh.

Keep production deployment credentials exclusively in the delivery pipeline. Use short-lived, repository-scoped GitHub App tokens. Keep signing keys and publisher credentials out of coding tasks. Reapply allowed patches to a clean base. Reject unauthorized paths, secret exposure, failed checks and changed revisions. Protect policy changes with independent tests and isolated rollout.

Require automated review, applicable SBOM and Dependency-Track checks, smoke tests and a tested rollback path. Serialize promotions per repository. Pause globally or per project. Quarantine repeated failures and retain redacted diagnostics. Keep private sources, prompts, credentials and internal data out of public records.

Test cancellation, duplicate delivery, stale results, credential isolation and restoration before enabling unattended work.
