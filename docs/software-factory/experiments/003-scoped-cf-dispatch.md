# Scoping unattended Cloud Foundry task dispatch to one runtime space

December 28, 2026 · [Factory 001](../milestones/001-remote-hugo-change.md) · [Issue 22](https://github.com/dashaun-cloud/dashaun-cloud-core/issues/22)

[The first probe](001-opencode-acp.md) and [the inference trial](002-acp-inference.md) ran with an interactive administrator session. Unattended execution requires a dedicated dispatcher account that can touch only one runtime space and cannot reach production or foundation controls.

## Space-per-runtime layout

We split worker execution into dedicated spaces under `dashaun-cloud`, one per agent runtime. We created `opencode` first and will add `codex`, `goose` and `tau` as those runtimes come online. The `factory` space remains for coordination and probes, while `prod` stays isolated behind the existing centralized GitHub Actions deployment path. Each runtime space gets its own dispatcher identity.

## Scoped identity and boundary checks

We created `factory-opencode-dispatcher` in UAA and assigned exactly two Cloud Foundry roles: `organization_user` on `dashaun-cloud` and `space_developer` on `dashaun-cloud/opencode`.

| Check | Expected | Observed |
| --- | --- | --- |
| Cloud Foundry roles | Only `organization_user` and `space_developer` in `opencode` | Exact 2 roles confirmed via `/v3/roles` |
| UAA groups | Standard user groups only, zero admin scopes | Confirmed: `cloud_controller.admin`, `scim.write`, `network.admin`, `doppler.firehose` and `clients.read` absent |
| Space listing (`GET /v3/spaces`) | Only `opencode` visible | HTTP 200, returned `["opencode"]` |
| Direct read of `prod` and `factory` space GUIDs | Denied or hidden | HTTP 404 for both spaces |
| Worker app environment and bindings | Zero service bindings and no dispatcher credentials | Confirmed: 0 service bindings; only `JBP_CONFIG_OPEN_JDK_JRE` set |
| Task commands | No credentials in command strings | Confirmed via `/v3/apps/{guid}/tasks` |

This account is used only for Cloud Foundry staging and task management in `dashaun-cloud/opencode`. It is separate from the Inkan `factoryacp` inference identity and from GitHub publishing credentials.

## Scoped staging and simultaneous tasks

Authenticated as `factory-opencode-dispatcher`, we staged `opencode-worker-probe` in `dashaun-cloud/opencode` with `cflinuxfs4`, `opencode_supply_arm64` (OpenCode 2.6.7), `java_buildpack` 5.0.6 (OpenJDK 25.0.3+11), zero web instances and no route.

We then started two simultaneous named tasks from the scoped identity.

| Task | Name | V3 state | Elapsed | Result |
| --- | --- | --- | ---: | --- |
| 1 | `f001-0022-acp` | `SUCCEEDED` | 12 s | ACP handshake succeeded; container destroyed |
| 2 | `f001-0022-cancel` | `FAILED` | 9 s | Cancelled cleanly (`task was cancelled`); container destroyed |

## Credential rotation and storage

We rotated the `factory-opencode-dispatcher` password, verified fresh authentication with the rotated credential and stored it in a user-only local file (`0600` inside a `0700` directory) outside repositories, worker droplets, task commands and logs.

## Revocation investigation: why Cloud Controller still accepted a UAA-revoked JWT

During testing, UAA token revocation returned HTTP 200 and UAA `/userinfo` immediately returned HTTP 401, yet Cloud Controller still returned HTTP 200 when given the same JWT immediately afterward. We investigated this behavior directly against Tetsube UAA and Cloud Controller before declaring revocation verified.

### Root cause

Inspecting UAA's `cf` OAuth client (`GET /oauth/clients/cf`) and the decoded metadata of a freshly issued dispatcher JWT showed:

- UAA issues stateless RS256 JWT access tokens (`kid: key-1`) with `access_token_validity: 1200` seconds (20 minutes) and `refresh_token_validity: 2592000` seconds (30 days).
- The `revocable` claim is unset (`null`), while `rev_sig` is present for UAA-side checks.
- Cloud Controller validates incoming RS256 JWTs locally against UAA's public signing keys (`/token_keys`), checking signature, scopes and `exp` without calling UAA online or checking `rev_sig`.

### Observed revocation results

We authenticated `factory-opencode-dispatcher` into an isolated temporary `CF_HOME`, confirmed baseline access, then tested both UAA revocation and Cloud Controller role removal against the exact same pre-revocation JWT and refresh token.

| Step | Endpoint | HTTP | Observed behavior |
| --- | --- | ---: | --- |
| Baseline | UAA `GET /userinfo` | 200 | Active session |
| Baseline | CC `GET /v3/spaces` | 200 | Returned `["opencode"]` |
| UAA revoke (as user) | UAA `GET /oauth/token/revoke/user/{guid}` | 200 | Invalidated UAA session (`ccadmin` lacked `tokens.revoke` and received 403) |
| After UAA revoke | UAA `GET /userinfo` | 401 | `invalid_token` (UAA checks `rev_sig` online) |
| After UAA revoke | UAA `POST /oauth/token` (`grant_type=refresh_token`) | 401 | `invalid_token` (session cannot mint new JWTs) |
| After UAA revoke | CC `GET /v3/spaces` and `GET /v3/apps/{guid}/tasks` | 200 | Accepted locally until the 1200-second `exp` passes |
| Remove CC role | CC `DELETE /v3/roles/{space_developer_guid}` | 202 | Async job reached `COMPLETE` |
| After CC role removal (same JWT) | CC `GET /v3/spaces` | 200 | Returned empty list `[]` |
| After CC role removal (same JWT) | CC `GET /v3/apps/{guid}` | 404 | App hidden immediately |
| After CC role removal (same JWT) | CC `POST /v3/apps/{guid}/tasks` | 404 | `CF-ResourceNotFound` (dispatch blocked immediately) |
| Restore CC role | CC `POST /v3/roles` | 201 | Restored exact 2 roles |
| Local cleanup | `cf logout` | 0 | Verified `AccessToken` and `RefreshToken` both empty in `config.json` |

### Operational revocation procedure

UAA token revocation alone stops token refresh and UAA endpoints immediately, but it leaves up to a 20-minute stateless window on Cloud Controller for an already-issued `cf` access token. Cloud Controller checks org and space roles against its own database on every request, so role removal is the authoritative immediate cutoff.

To revoke a compromised dispatcher immediately:

1. Delete the user's Cloud Controller `space_developer` role (and `organization_user` if decommissioning) to block all API reads and task creation immediately.
2. Rotate the UAA password or deactivate the UAA account, and revoke UAA tokens so no refresh token or login can mint new JWTs.
3. Run `cf logout` and delete any cached `CF_HOME` session directories.

As a future hardening step, a dedicated UAA OAuth client with a shorter `access_token_validity` can reduce the stateless JWT lifetime further, while Cloud Controller role removal remains the immediate kill switch.

## Cross-space task visibility

Splitting runtimes into separate spaces requires one operator view across spaces. We preserved the tested visibility helper at [scripts/factory-tasks.sh](../../../scripts/factory-tasks.sh).

```bash
export CF_HOME="$HOME/.cf-homes/dashaun-cloud-factory"
scripts/factory-tasks.sh
scripts/factory-tasks.sh SUCCEEDED,FAILED,RUNNING,PENDING,CANCELING
```

The script queries V3 tasks across `factory`, `opencode`, `codex`, `goose` and `tau` when those spaces exist, printing space, app, sequence ID, job name, state and UTC creation timestamp.
