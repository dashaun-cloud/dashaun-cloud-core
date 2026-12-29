# Packaging a checksummed ARM64 Hugo worker and proving a remote baseline

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · [Issue 12](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/12)

The previous experiments verified disposable Java 25 tasks, native OpenCode 2.6.7 over ACP, authenticated local inference, and space-scoped dispatch in `dashaun-cloud/opencode`. Building `dashaun.com` remotely adds three missing tools on `cflinuxfs4` ARM64: Git (with HTTPS submodule support), Hugo Extended 0.172.3 and Dart Sass 1.109.0.

## Checksummed supply buildpack (`hugo_supply_arm64`)

We packaged an offline, opt-in Cloud Foundry supply buildpack (`bin/detect` exits 1 so no app selects it automatically) and registered it on `cflinuxfs4` at position 5. The buildpack pins the exact Hugo Extended and Dart Sass versions used by the existing site workflow, plus Ubuntu 22.04 (`jammy`) ARM64 Git with its missing `libcurl-gnutls` runtime shared libraries.

| Component | Version | Target | Archive SHA-256 |
| --- | --- | --- | --- |
| Hugo Extended | `0.172.3` | `linux-arm64` | `a8b0618de7db91fddc5f865ad85a45e50722452a09b988a6b74c569ac6b5b931` |
| Dart Sass | `1.109.0` | `linux-arm64` | `be80b70da23755f7cdacd5bbe9f329f43f7cffa9783196ac537d90f19bda8ba0` |
| Git bundle (Ubuntu `jammy` `.deb`s) | `1:2.34.1-1ubuntu1.20` | `linux-arm64` | `3e64bdf18d74842ae99c47bf4ee2886376388e4a83bc4929982b475fbc190c56` |
| Buildpack archive | `1.0.0` | `cflinuxfs4` | `5309aa683528a073054c4ed15acd473ab8c8a4a7bc6615f9d5361a690800144b` |

During staging (`bin/supply`), the buildpack checks `uname -m` equals `aarch64`, runs `sha256sum -c` against all three bundled archives, installs them into `$DEPS_DIR/$IDX`, writes a `profile.d/hugo-worker.sh` script pointing `GIT_SSL_CAINFO` at `/etc/ssl/certs/ca-certificates.crt`, and executes `hugo version`, `sass --version` and `git --version` before staging succeeds.

## Scoped staging and failures that mattered

Using the scoped `factory-opencode-dispatcher` account in `dashaun-cloud/opencode`, we staged `hugo-worker-probe` with `hugo_supply_arm64` and `java_buildpack` 5.0.6 (OpenJDK 25.0.3+11), zero web instances and no route.

Three operational constraints surfaced directly during testing:

1. **Per-container disk ceiling:** Pushing with `disk_quota: 4G` failed immediately with `requested 4096 MB - must be less than 2048 MB`. Changing the manifest to `disk_quota: 2G` succeeded; upload and staging completed in 47.6 seconds.
2. **Memory ceiling during Hugo builds:** Task 2 (`1G` memory) cloned the private repository and its theme submodule in 6.4 seconds, then died with `Exit status 137` (OOM kill) during `hugo --gc --minify`. Raising task memory to `2G` while capping the Java wrapper heap at `-Xmx192m` resolved the OOM completely.
3. **Slow packfile transfer over HTTP/2:** Task 3 cloned slowly (`204 s`) past a 180-second wait window and was terminated cleanly. Passing `http.version=HTTP/1.1` via `GIT_CONFIG_*` brought subsequent full-history clones with submodules back to 6.5 to 6.8 seconds (though network variance still occurred on task 7 at 133 s).

## Verified runs

Every task ran on `hugo-worker-probe` (`39c6807a-8b35-4580-8ff5-44f0511b715c`) in `dashaun-cloud/opencode` via `factory-opencode-dispatcher`.

| Task | Name | Memory | V3 state | Elapsed | Key observation |
| --- | --- | ---: | --- | ---: | --- |
| 1 | `f001-0012-tools` | 1G | `SUCCEEDED` | 7 s | Verified Java 25.0.3+11-LTS (`aarch64`), Git 2.34.1, Hugo Extended 0.172.3, Dart Sass 1.109.0 and HTTPS `git ls-remote` on `hugo-coder`. |
| 2 | `f001-0012-baseline1` | 1G | `FAILED` | 20 s | Cloned 353 commits + submodule in 6.4 s; OOM-killed (`Exit status 137`) during `hugo --gc --minify`. |
| 3 | `f001-0012-b1` | 2G | `FAILED` | 228 s | Slow HTTP/2 clone (`204 s`); terminated cleanly before retry with HTTP/1.1. |
| 4 | `f001-0012-run1` | 2G | `SUCCEEDED` | 33 s | Clean start; cloned in 6.8 s; wrote `/tmp/f3-isolation-marker`; built 731 files (386 HTML, 217,910,511 bytes, `index.html` 10,534 bytes) in 15.4 s. |
| 5 | `f001-0012-run2` | 2G | `SUCCEEDED` | 33 s | Clean start confirmed marker absent; cloned in 6.5 s; identical output (731 files, 386 HTML, 217,910,511 bytes, `index.html` 10,534 bytes) in 15.5 s. |
| 6 | `f001-0012-isolation` | 1G | `SUCCEEDED` | 9 s | Verified `/tmp/f3-isolation-marker` absent, `/tmp/f3-work` absent and checkout token absent (`token_present=false`). |
| 7 | `f001-0012-failbuild` | 2G | `FAILED` | 139 s | Cloned cleanly; injected invalid TOML into ephemeral `/tmp/f3-work/hugo.toml`; `hugo --gc --minify` exited 1 in 91 ms. |

## Credential isolation and cleanup

A fine-grained GitHub PAT restricted to `Contents: Read-only` on the private site repository lived locally at `0600` permissions outside all repositories. For each checkout trial, the dispatcher patched the probe's environment immediately before `cf run-task` and cleared it immediately afterward. Inside the task, `HugoWorker` used an ephemeral `0700` `GIT_ASKPASS` helper that was deleted in a `finally` block right after `git submodule update --init --recursive`, checked that the Git remote URL contained no credentials, and stripped `F3_GIT_READ_TOKEN` and `GIT_ASKPASS` from the child process environment before launching `hugo --gc --minify`.

Post-run audit confirmed:
- Zero credentials left in `hugo-worker-probe` environment variables (only `JBP_CONFIG_OPEN_JDK_JRE`).
- Zero service bindings and zero token occurrences in recent logs.
- Diego cell logs recorded container destruction for tasks 4, 5, 6 and 7, with zero running or pending tasks afterward.
- The private site repository `main` HEAD remained unchanged at `de9c5435002767433c6fdb8c3098620dbd9af801`.
