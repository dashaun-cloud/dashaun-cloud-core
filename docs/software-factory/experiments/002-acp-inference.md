# An 18-byte acceptance test for a disposable coding agent

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · [Issue 21](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/21)

[The first probe](001-opencode-acp.md) stopped at ACP initialization. The next question was whether a locally hosted model could use a tool inside an empty workspace. A small file made the answer easy to verify.

The prompt requested just `hello.txt` containing `Hello from Tetsube`. After the harness closed, Java checked the directory count, file type without following links, size and UTF-8 content. A trailing newline would fail the test.

## What ran

Cloud Foundry staged a route-free Spring Boot 4.2.0 CLI with Java 25, Spring AI ACP Harness Client 0.9.0 and OpenCode 2.6.7 on ARM64. The harness launched OpenCode over stdio. The worker forwarded inference to the local AgentGateway. Gateway logs confirmed the factory identity and DeepSeek-V4.1-Flash-1214.

| CF task | V3 duration | Model requests | Input tokens | Output tokens | Tool calls | Verified bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 5 · isolated1 | 20 s | 3 | 3,760 | 255 | 1 | 18 |
| 6 · isolated2 | 21 s | 3 | 3,739 | 214 | 1 | 18 |

Each row sums three gateway usage records. The ACP context readings of 1,729 and 1,709 measure a different quantity. V3 duration includes container startup and shutdown. The cell logged destruction of both containers. The app retained zero instances and zero routes.

## The failed test that mattered

Tasks 1 and 2 wrote the correct file. Task 3 exposed a flaw in the network boundary. It could still connect to GitHub because a broader Cilium rule allowed public egress. Kubernetes allow rules add together.

We kept the existing cluster rules and added explicit Cilium denies for this app's task pods. Task 4 connected to the gateway and failed to connect to GitHub within five seconds. Tasks 5 and 6 repeated the original assignment with those restrictions active. Task 7 used an external three-second timeout without a token. It observed exit 124 and checked that no Java or OpenCode process remained. The wrapper exited successfully.

## Identity and limits

Inkan registered a dedicated client through a rolling deployment. The public signing key set remained unchanged. A trusted operator-side script requested a 120-second token and checked the issuer, subject, audience, scope and remaining lifetime. A request without authorization returned 401. A valid request returned 200. The same endpoint still returned 200 at approximately 54 seconds after expiry and returned 401 at 62 seconds. Allow for that measured grace period when planning revocation.

The client secret stayed outside the task. The test dispatcher temporarily set a short-lived bearer on this dedicated CF app at task creation and then removed it. No GitHub credential or service binding was present. Never use this app-wide handoff with concurrent jobs. Use a job-specific credential broker before accepting arbitrary repositories.

The relay exposed only a single model to OpenCode. A negative test rejected a different model with 403. The relay uses the internal HTTP service. This checks model selection at the worker. It does not prove gateway-side model authorization, audience enforcement or end-to-end transport encryption. Treat this as an isolated experiment.

## Reproduction

Use the [probe files](factory-acp/) in an isolated factory space. The example takes the internal gateway address from F16_GATEWAY_URL. The live probe used a fixed service address. Resolve the address from the trusted deployment environment. Never take it from a prompt. The app GUID in both policy templates must match the new CF app. Apply the policies before dispatch. Verify egress again after each policy change.

```bash
set -e
cf target
mvn -B -ntp package
cf push -f acp.yml --task
```

Have a trusted dispatcher supply fresh short-lived access for each trial. Keep authentication values out of the command and manifest. Use a separate task name per run.

```bash
cf run-task factory-acp-probe --name isolated1 -m 2G -k 2G \
  -c 'exec "$JAVA_HOME/bin/java" -Xmx384m -cp . org.springframework.boot.loader.launch.JarLauncher'
cf tasks factory-acp-probe
cf logs factory-acp-probe --recent | grep 'OUT F16 '
```

Require the verified byte count and a successful task state. Repeat in a new task. This probe uses a blank directory and never checks out site source.
