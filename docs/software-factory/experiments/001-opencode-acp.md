# Can a disposable Cloud Foundry task run a coding agent on ARM64?

## December 28, 2026 · Preflight

The goal is to move one navigation link from a clean laptop without storing a checkout there. Start with a smaller question. Can a second task see a file from the first?

| Check | Observation | Remaining test |
| --- | --- | --- |
| Host and nodes | uname reported aarch64. Kubernetes reported arm64 on the control plane and both workers. | Check the JVM and the OpenCode ELF header inside a task. |
| Workload image | Sampled running workloads used cflinuxfs4-arm64:1.333.0. | Verify the actual staged stack and task quota. |
| [Supply buildpack](https://github.com/cpage-pivotal/opencode-supply-buildpack/tree/f3a4af9cc2e02040ebf4aa255a31f16a7ac1a6e0) | The manifest pins OpenCode 2.6.7 and the ARM64 digest. Its profile exports OPENCODE_CLI_PATH and disables self-update. | Verify both exports in a task. |
| [Harness](https://github.com/spring-ai-community/spring-ai-acp-harness-client/blob/main/docs/runtimes/opencode.md) | The adapter starts opencode acp over stdio. Workspace configuration can override application settings. | Test the starter in a separate worker. Enforce model access outside the repository. |
| CF access | The buildpack inventory returned CF-NotAuthenticated. Neither client had a configured CF CLI session. | Obtain scoped factory-space access and repeat. |

These are preflight observations. No task has run yet.

## Experiment sequence

1. Stage the route-free Java CLI. Run a marker writer, a fresh reader and a cancellable sleeper. Capture terminal states independently.
2. Supply OpenCode before the Java buildpack. Compare architecture and version with the manifest. Time staging separately from startup.
3. Connect the ACP harness to local inference. Ask for hello.txt containing exactly “Hello from Tetsube”. Verify 18 UTF-8 bytes and no extra files in the workspace. Repeat in a fresh task.
4. Introduce a read-only checkout, validate a navigation patch independently and hand the verified diff to a trusted PR writer. Follow the GitHub Actions run to production.

## Which component needs which credential?

| Boundary | Access |
| --- | --- |
| CF dispatcher | Stage and manage tasks in the isolated factory space. Keep its login outside the worker. |
| Model client | Obtain short-lived AgentGateway access for the approved route through a dedicated factory identity. Test denied and expired access. |
| Checkout | Use repository-scoped read access. Remove credentials before the editor starts. |
| PR writer | Use a separate app with independent bindings. Mint a scoped GitHub App token for the approved repository. Apply a checked patch without running project code. |
| Site delivery | Keep deployment credentials in the existing GitHub Actions pipeline. |

A different command on the same app can inherit the same bindings. Separate the apps where their privileges differ. Keep long-lived signing keys and client secrets in a trusted broker. Verify the gateway supports the required token lifetime and audience before enabling unattended calls.

## Evidence to collect for each run

Record the date, revision, sanitized command, expected result, observed result, duration and cleanup check. For failures, record the smallest reproduction, change and retest. Save model name and usage when reported. Redact credentials, private source, raw environment and private endpoints. Use a public fixture for screenshots.

The first demo should show the task ending, its workspace disappearing, and the evidence that outlives it.
