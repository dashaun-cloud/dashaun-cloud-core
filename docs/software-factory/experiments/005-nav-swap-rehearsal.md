# Rehearsing the dashaun.com navigation swap in a disposable Tetsube task

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · F4 (`dashaun/dashaun-hugo-src#3`)

After [proving the ARM64 Hugo worker baseline](004-hugo-worker-baseline.md), we rehearsed the target Factory 001 change on Tetsube without touching the live repository or checking out source on a laptop. The rehearsal cloned `main` with submodules, built the baseline, swapped the `Work` and `Posts` menu weights in `hugo.toml`, enforced a strict diff guardrail, rebuilt with `hugo --gc --minify`, parsed the rendered DOM with Jsoup 1.24.1 and discarded the workspace.

## Findings that improved the verifier

1. **Minifier quote normalization (task 8):** Running `hugo --gc --minify` rewrote single-quoted strings inside the inline `TwitchMenuStatus` script to double quotes (`getElementById("twitch-status")`). Task 8 caught our initial single-quote substring assertion immediately; updating the Jsoup script check to accept both quote styles fixed it.
2. **Bounded clone retry (tasks 9, 10 and 13):** Large Git HTTPS clones over `libcurl-gnutls` intermittently stalled past 120 seconds, while normal clones finished in 6.5 seconds. Adding a 45-second per-attempt process timeout with up to three retries inside `HugoWorker` caught a live stall on task 13 attempt 1 (`exit=124`) and recovered in 6.3 seconds on attempt 2.

## Verified rehearsal runs

Both trials ran on `hugo-worker-probe` (`39c6807a-8b35-4580-8ff5-44f0511b715c`, Java 25.0.3+11-LTS, Hugo Extended 0.172.3, Dart Sass 1.109.0, Git 2.34.1, Jsoup 1.24.1) in `dashaun-cloud/opencode` via `factory-opencode-dispatcher`.

| Task | Name | V3 state | Elapsed | Observed result |
| --- | --- | --- | ---: | --- |
| 12 | `f001-0004-rehearse4` | `SUCCEEDED` | 32 s | Cloned `de9c543` + submodule `5c70217` in 6.6 s; baseline built in 16.2 s (`About,Work,Posts,Book,Events,Javagrunt`); diff guard passed (`hugo.toml`, 4 changed lines); swapped rebuild took 581 ms; Jsoup verified `About,Posts,Work,Book,Events,Javagrunt`, unchanged hrefs, `li#twitch-status` and `TwitchMenuStatus` across `public/index.html`, `public/posts/index.html` and `public/work/index.html`. |
| 13 | `f001-0004-reject4` | `FAILED` | 74 s | Recovered from attempt 1 clone timeout (`exit=124`) on attempt 2; injected an unrelated edit (`README.md`); diff guardrail exited 1 (`POLICY_REJECT unexpected_paths=[README.md, hugo.toml]`) before rebuilding. |

### Verified public destinations (unchanged)

| Order after swap | Label | Verified `href` |
| ---: | --- | --- |
| 1 | About | `https://dashaun.com/posts/let-me-introduce-myself/` |
| 2 | Posts | `https://dashaun.com/posts/` |
| 3 | Work | `https://dashaun.com/work/` |
| 4 | Book | `https://dashaun.com/books/pro-spring-boot-4/` |
| 5 | Events | `https://dashaun.com/events/` |
| 6 | Javagrunt (`#twitch-status`) | `https://twitch.tv/javagrunt` |

## Cleanup and discard verification

- Rehearsal changes were never committed or pushed; `dashaun/dashaun-hugo-src` remained at `de9c5435002767433c6fdb8c3098620dbd9af801` with zero new branches or pull requests.
- `hugo-worker-probe` retained only `JBP_CONFIG_OPEN_JDK_JRE`, zero service bindings and zero token occurrences in logs.
- Diego destroyed every disposable task container after completion.
