# Software change

1. Resolve the domain through an allowlisted catalog. Load the repository, toolchain, acceptance tests and publisher.
2. Persist the request ID, policy version, base SHA and budget. Lease one task and record its CF identifier.
3. Clone with required submodules in the task. Build a clean baseline. Stop if the baseline fails.
4. Run the bounded editor. Return a patch and explanation. Treat an already satisfied request as a successful no-op.
5. Reproduce the patch independently. Check the diff, build, rendered output and policy. Reject a changed base.
6. Commit and push from a trusted Tetsube task. Open one PR per job. Recheck both revisions before merge.
7. Let the existing GitHub Actions workflow publish once. Match the run to the merged revision. Smoke-test the public URL. Restore the last healthy artifact on failure.
8. Record outcomes, remove workspaces and reconcile the issue. Resume interrupted jobs from verified external state.
