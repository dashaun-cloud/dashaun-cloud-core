# Factory 001 live delivery: moving Posts before Work on dashaun.com

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · F7 (`dashaun/dashaun-hugo-src#4`)

Factory 001 completed its exit test from a checkout-free laptop: OpenCode 2.6.7 edited `hugo.toml` over ACP using local inference on Tetsube, a separately staged trusted PR writer opened a single-commit pull request with a short-lived repository-scoped GitHub App token, an independent clean-checkout task validated the rendered site with Jsoup, and the existing GitHub Actions workflow published the update to `dashaun.com`.

## End-to-end execution sequence

| Stage | App / Space | Identity | Task / Run | Result | Key evidence |
| --- | --- | --- | --- | --- | --- |
| 1 · ACP coding edit | `opencode-hugo-worker` (`opencode`) | `factory-opencode-dispatcher` + `dashaun-factory-writer` (`contents: read`) + Inkan `factoryacp` | `f001-0007-opencode` (`seq=1`) | `SUCCEEDED` (54 s) | Cloned `de9c543` + submodule `5c70217` in 7.3 s; `DeepSeek-V4.1-Flash-1214` ran 4 gateway calls, 2 tools, 4,476 context tokens in 14.2 s; diff guard verified `hugo.toml` only (4 lines); Hugo built in 16.3 s; Jsoup verified `index`, `posts`, `work`. Read token revoked (`HTTP 204`). |
| 2 · Trusted PR writer | `factory-pr-writer` (`factory`, `java_buildpack` only) | `dashaun-factory-writer` (`contents: write`, `pull_requests: write`, `dashaun-hugo-src` only) | `f001-0007-publish2` (`seq=8`) | `SUCCEEDED` (13 s) | Created PR #5 (`factory/f7-nav-swap`, commit `af10aa39`, `hugo.toml` +2/-2 only) via Git Data API without executing repo code or Git hooks. Writer token revoked (`HTTP 204`). |
| 3 · Independent clean verification | `hugo-worker-probe` (`opencode`, zero OpenCode/write creds) | `factory-opencode-dispatcher` + `dashaun-factory-writer` (`contents: read`) | `f001-0007-verify-pr5` (`seq=14`) | `SUCCEEDED` (32 s) | Cloned `factory/f7-nav-swap` cleanly, verified `base=de9c543` and `head=af10aa39`, verified diff (`hugo.toml` only), built with Hugo Extended `0.172.3` + Dart Sass `1.109.0` (15.6 s), and passed Jsoup checks across `index`, `posts`, `work`. Read token revoked (`HTTP 204`). |
| 4 · Merge and existing delivery | GitHub Actions (`build-and-deploy.yml`) | Existing site workflow (`dashaun/dashaun.github.io`) | Run `52460806464` | `success` (62 s) | Rechecked both SHAs before squash-merging PR #5 (`99932def07822b90c308df366bc5d1fda1897223`) and deleting `factory/f7-nav-swap`. Published `d2800fe33eccb873d6899d02bee8c55d9851a73a` to `dashaun/dashaun.github.io`. |
| 5 · Production smoke check | Public HTTPS (`https://dashaun.com/`) | Read-only HTTP + Jsoup `1.24.1` | `LiveSiteSmokeCheck` | `PASS` | Verified HTTP `200` on `/`, `/posts/`, and `/work/` with `#header-navigation-list` order `About, Posts, Work, Book, Events, Javagrunt`, all six unchanged `href`s, `li#twitch-status`, and `TwitchMenuStatus` script. |

## Failure caught and fixed during execution

Task `f001-0007-publish` (`seq=7`) failed in `TrustedPrWriter.extractJsonString` with a Java regex stack overflow while matching the 5 KB base64 `content` field of the real `hugo.toml` (the smaller 200-byte F6 fixture had not triggered recursion depth limits). Replacing the regex with a linear character scanner resolved the failure; task `f001-0007-publish2` (`seq=8`) succeeded in 13 seconds.

## Revisions and recovery evidence

- **Source base revision:** `de9c5435002767433c6fdb8c3098620dbd9af801`
- **PR #5 head revision:** `af10aa3908bd85b78b918e8e8566fef2f4ac48cb`
- **Merged `main` revision:** `99932def07822b90c308df366bc5d1fda1897223`
- **Existing delivery workflow run:** `https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464`
- **Previous healthy `dashaun/dashaun.github.io` revision:** `2a8845bca2da6bbaccf4735de2c62c5e25cd161c`
- **New live `dashaun/dashaun.github.io` revision:** `d2800fe33eccb873d6899d02bee8c55d9851a73a`
- **Recovery path:** Revert `99932def07822b90c308df366bc5d1fda1897223` on `dashaun/dashaun-hugo-src` `main` so `build-and-deploy.yml` republishes the prior menu order automatically, or restore `2a8845bca2da6bbaccf4735de2c62c5e25cd161c` on `dashaun/dashaun.github.io`.

## Cleanup and credential audit

- All short-lived GitHub App installation tokens were revoked immediately (`DELETE /installation/token` HTTP 204).
- All three Tetsube apps (`opencode-hugo-worker`, `hugo-worker-probe`, `factory-pr-writer`) retain only `JBP_CONFIG_OPEN_JDK_JRE`, zero web instances, zero routes, zero running tasks, and zero leaked tokens in logs.
- No repository was checked out on the laptop.
