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

These observations preceded the runs below. The saved cfctx session resolved the authentication issue.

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

## December 28, 2026 · The first three tasks

The first apparent blocker was local context selection. The saved cfctx session worked. Check the target before changing anything. The selected account has broad privileges. The factory still needs a dedicated deployer for unattended use.

The factory space started empty with no service bindings or space quota. The org default reported 100 GB total memory. The probe used 1 GB memory and 2 GB disk per task. It had zero web instances and no route. The initial push took 38.3 seconds including upload and staging.

| Task | V3 result | Elapsed | Independent observation |
| --- | --- | --- | --- |
| 1 · write | SUCCEEDED | 9 s | Java 25.0.3+11-LTS on aarch64 wrote a random 36-byte marker in /tmp. |
| 2 · sleep | FAILED | 11 s | After the sleeper started, terminate-task produced the reason “task was cancelled”. |
| 3 · read | SUCCEEDED | 7 s | A fresh task started after the writer exited. The same path was absent. |

The cell logged destruction of all three containers. These checks demonstrate disposable local files in this run. They do not establish isolation of service credentials or mounted volumes. Java reported host-scale usable disk, so use the CF task settings for the requested quota.

GitHub API returned HTTP 200. The gateway root returned HTTP 404. That response confirms HTTPS connectivity only. Test an authenticated inference request separately.

## The staging failure

Java buildpack 5.0.6 staged the probe on cflinuxfs4. Adding the pinned supply buildpack by Git URL failed before its installer started.

```text
exec: "git": executable file not found in $PATH
```

A task on the previous droplet found Bash, tar, gzip and sha256sum. It could not find Git, curl or jq. The supply script checks for curl even when dependencies are cached. Test staging dependencies separately from runtime dependencies. Future repository tasks also need an explicit Git installation or a Java Git client.

## Test the executable independently

Use Java HTTPS inside a disposable task to download the pinned [Linux ARM64 archive](https://github.com/anomalyco/opencode/releases/tag/v2.6.7). Verify its SHA-256 before extraction. Check ELF machine ID 183, disable updates and execute the version command. This is a diagnostic. It downloads the binary on each invocation and does not test supply buildpack staging.

Task 5 verified the digest and ran the native executable. The probe expected `2.6.7`. The binary printed `opencode v2.6.7`. Fix the assertion. Task 6 used a stale JAR after a compiler error. Gate the push on compilation, packaging and a JAR contents check.

```bash
cf target
cf push -f a.yml --task
cf run-task factory-f1-probe -m 1G -k 2G --name write -c 'exec "$JAVA_HOME/bin/java" -Xmx192m -cp . Probe write'
cf tasks factory-f1-probe
# Wait for write to succeed before running read.
cf run-task factory-f1-probe -m 1G -k 2G --name read -c 'exec "$JAVA_HOME/bin/java" -Xmx192m -cp . Probe read'
cf logs factory-f1-probe --recent
```

Task 7 completed in 15 seconds including the download. The Java probe started OpenCode and sent a single ACP initialize request over stdio. It observed protocol version 1, terminated the child process and exited successfully.

```text
F1 verified SHA256
opencode v2.6.7
F1 ARM64 ELF updates disabled version=opencode v2.6.7
F1 ACP initialize protocolVersion=1
```

Tasks 8 and 9 repeated the write and read test after restaging. The fresh reader found no marker. This proves native execution and protocol negotiation. The Spring AI adapter, model authentication and inference still need their own tests.

## Reproduce the diagnostic

Use a fresh working directory and an empty factory space. The probe uses fixed paths for disposable tasks only. Save the following snippets with the specified names. Use Java 25 and the CF CLI. Review outbound access before running.

```bash
set -e
javac --release 17 Probe.java Fetch.java Handshake.java
jar --create --file probe.jar --main-class Probe Probe.class Fetch.class Handshake.class
jar tf probe.jar | grep -x Handshake.class
cf target
cf push -f a.yml --task
cf run-task factory-f1-probe -m 1G -k 2G --name acp-v1 -c 'export OPENCODE_CLI_PATH=/tmp/opencode OPENCODE_DISABLE_AUTOUPDATE=1; exec "$JAVA_HOME/bin/java" -Xmx192m -cp . Handshake'
```

### Probe.java

```java
import java.nio.file.*;
import java.net.*;
import java.util.*;
public class Probe {
 public static void main(String[] args) throws Exception {
  var file=Path.of("/tmp/factory-f1-7ad51");
  System.out.println("F1 mode="+args[0]+" JVM="+Runtime.version()+" arch="+System.getProperty("os.arch")+" heap="+Runtime.getRuntime().maxMemory()+" disk="+Files.getFileStore(file.getParent()).getUsableSpace());
  switch(args[0]){
   case "write" -> { Files.writeString(file,UUID.randomUUID().toString(),StandardOpenOption.CREATE_NEW);System.out.println("F1 marker="+Files.size(file));
    for(String host:List.of("api.github.com","agentrouter.dashaun.ai")) {
     var c=(HttpURLConnection)URI.create("https://"+host+"/").toURL().openConnection();
     c.setInstanceFollowRedirects(false);c.setConnectTimeout(5000);c.setReadTimeout(5000);
     System.out.println("F1 "+host+" HTTP "+c.getResponseCode());c.disconnect();
    }}
   case "read" -> {if(!Files.notExists(file))throw new Exception("isolation");System.out.println("F1 fresh");}
   case "sleep" -> Thread.sleep(180000);
   case "version" -> {var path=Path.of(System.getenv("OPENCODE_CLI_PATH"));try(var in=Files.newInputStream(path)){var h=in.readNBytes(20);if(h[0]!=127||h[1]!=69||h[2]!=76||h[3]!=70||(h[18]&255)!=183||h[19]!=0)throw new Exception("not ARM64");}
    if(!"1".equals(System.getenv("OPENCODE_DISABLE_AUTOUPDATE")))throw new Exception("auto-update");
    var p=new ProcessBuilder(path.toString(),"--version").start();var v=new String(p.getInputStream().readAllBytes()).trim();
    System.out.println("F1 ARM64 ELF updates disabled version="+v);if(p.waitFor()!=0||!v.equals("opencode v2.6.7"))throw new Exception("version");}
   default -> throw new IllegalArgumentException();
  }
 }
}
```

### Fetch.java

```java
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
class Fetch {
 public static void main(String[] args) throws Exception {
  var url = URI.create("https://github.com/anomalyco/opencode/releases/download/v2.6.7/opencode-linux-arm64.tar.gz");
  var digest = MessageDigest.getInstance("SHA-256");
  var con = url.toURL().openConnection();
  con.setReadTimeout(60000); con.setConnectTimeout(10000);
  var archive=Path.of("/tmp/oc.tgz");
  try(var in=new DigestInputStream(con.getInputStream(),digest)){ Files.copy(in,archive); }
  if(!HexFormat.of().formatHex(digest.digest()).equals("0dfa90d9c80b232d017b6d14432306e47ed491eb9e99efdf2a8c2b4e261ee184"))throw new Exception("checksum");
  System.out.println("F1 verified SHA256");
  if(new ProcessBuilder("tar","-xzf",archive.toString(),"-C","/tmp","opencode").inheritIO().start().waitFor()!=0) throw new Exception("extract");
  var p=new ProcessBuilder("/tmp/opencode","--version").inheritIO().start();
  if(p.waitFor()!=0)throw new Exception("exit "+p.exitValue());
  Probe.main(new String[]{"version"});
 }
}
```

### Handshake.java

```java
import java.io.*;
import java.util.concurrent.*;
class Handshake {
 public static void main(String[] args) throws Exception{
  Fetch.main(args);
  var p = new ProcessBuilder("/tmp/opencode","acp").redirectError(ProcessBuilder.Redirect.DISCARD).start();
  try {
   var out = p.outputWriter();
   out.write("""
   {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{}}}""");
   out.newLine();out.flush();
   var in=p.inputReader();
   var reply=CompletableFuture.supplyAsync(()->{try{return in.readLine();}catch(Exception e){throw new RuntimeException(e);}}).get(40,TimeUnit.SECONDS);
   if(reply==null || !reply.replace(" ","").contains("\"protocolVersion\":1")||!reply.contains("\"result\""))throw new IOException("ACP initialization failed");
   System.out.println("F1 ACP initialize protocolVersion=1");
  } finally {p.destroy(); if(!p.waitFor(5,TimeUnit.SECONDS))p.destroyForcibly();}
 }
}
```

### a.yml

```yaml
applications:
- name: factory-f1-probe
  path: probe.jar
  stack: cflinuxfs4
  memory: 1G
  disk_quota: 2G
  no-route: true
  instances: 0
  buildpacks:
  - java_buildpack
  env:
    JBP_CONFIG_OPEN_JDK_JRE: '{ jre: { version: 25.+ } }'
```

## December 28, 2026 · The packaged run

The first probe fetched OpenCode on every run. The second probe contained only Probe.class and Handshake.class. The buildpack supplied the executable. This made it possible to test the path an unattended task will use.

### Build and register

Start from [f3a4af9](https://github.com/cpage-pivotal/opencode-supply-buildpack/tree/f3a4af9cc2e02040ebf4aa255a31f16a7ac1a6e0). Cache the ARM64 dependencies with scripts/cache-dependencies.sh. Verify the jq and OpenCode digests against the manifest. The local package has two changes.

1. Remove curl from the prerequisite loop in bin/supply. Keep tar and gzip.
2. Return failure immediately from download_atomic in lib/installer.sh. A missing bundled dependency must fail staging.

The ZIP contains bin, lib, config, dependencies, VERSION and LICENSE at its root. Preserve executable permissions for bin/detect and bin/supply. The deployed ZIP has SHA-256 `30c121bcf807f473de0b8a82f0bb5cea3649bc3b5eae4fd7745eef4432a2145f`. Archive timestamps can change the ZIP digest on rebuild.

The 129,422,976-byte package exceeded the public proxy limit. Upload through the direct CF endpoint with certificate verification. Register disabled, check READY, then enable. The package occupies position 4 on cflinuxfs4. Its detect script exits 1. Apps must select it explicitly.

### Repeat the experiment

In Handshake.java above, replace Fetch.main(args) with Probe.main(new String[]{"version"}). Replace the literal /tmp/opencode path with System.getenv("OPENCODE_CLI_PATH"). Save this manifest as packaged.yml.

```yaml
applications:
- name: factory-f1-probe
  path: probe.jar
  stack: cflinuxfs4
  memory: 1G
  disk_quota: 2G
  no-route: true
  instances: 0
  buildpacks:
  - opencode_supply_arm64
  - java_buildpack
  env:
    JBP_CONFIG_OPEN_JDK_JRE: '{ jre: { version: 25.+ } }'
```

```bash
set -e
javac --release 17 Probe.java Handshake.java
jar --create --file probe.jar --main-class Probe Probe.class Handshake.class
cf target
cf push -f packaged.yml --task
cf run-task factory-f1-probe -m 1G -k 2G --name packaged-acp -c 'exec "$JAVA_HOME/bin/java" -Xmx192m -cp . Handshake'
cf tasks factory-f1-probe
cf logs factory-f1-probe --recent
```

The V3 build took 54 seconds. The full push took 66 seconds. Staging verified both SHA-256 values and reported a 204 MB droplet. OpenCode came from the supplied path with updates disabled. The probe checked its ARM64 ELF header and exact version.

| Task | V3 elapsed | Result |
| --- | --- | --- |
| 10 · packaged-acp | 10 s | OpenCode 2.6.7 returned ACP protocol version 1. |
| 11 · packaged-write | 12 s | Wrote a 36-byte marker. |
| 12 · packaged-read | 9 s | Confirmed the marker was absent. |

All three tasks succeeded. The cell confirmed container destruction. The staged app has zero running instances and no route. These observations cover a single trial. Task time includes scheduling and teardown.

The interactive operator had administrator privileges. [Issue 22](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/22) tracks a dedicated dispatcher. [Issue 21](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/21) covers the Spring AI harness and authenticated inference. This experiment stopped at ACP initialization.

[Next experiment · A local model writes exactly 18 bytes through the Spring AI ACP harness](002-acp-inference.md)
