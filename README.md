# dashaun-cloud-core

![Java](https://img.shields.io/badge/Java-25-blue)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.1.1-6DB33F)
![Spring Modulith](https://img.shields.io/badge/Spring%20Modulith-2.2.0-6DB33F)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1)
![Cloud Foundry](https://img.shields.io/badge/Cloud%20Foundry-Java%20Buildpack-2c80e8)
![SLSA](https://img.shields.io/badge/SLSA-Build%20Level%203-brightgreen)
![License](https://img.shields.io/badge/License-Apache%202.0-blue)

## What is dashaun-cloud-core?

dashaun-cloud-core is a self-hosted Spring Modulith backend for the [dashaun.cloud](https://dashaun.cloud) Software Factory. Its Chronicle API records dependency upgrades, security findings and patches, Cloud Foundry restages, features, chaos experiments, launches, and releases in an immutable PostgreSQL timeline across domains such as dashaun.group, dashaun.cc, and dashaun.dev. The master timeline answers what changed across the factory, and the per-domain timeline answers what changed for a specific site or environment.

The service is built on Spring Boot 4.2.1.1, Spring Modulith 2.2.0, Java 25, Spring Data JDBC, PostgreSQL 16, Flyway, OpenTelemetry, and JSpecify. Releases are built to [SLSA Build Level 3](https://slsa.dev/spec/v1.0/levels) with signed provenance and a CycloneDX SBOM submitted to OWASP Dependency-Track.

## How is the Software Factory backend organized?

One deployable Spring Boot application contains fifteen Spring Modulith modules with strict compile-time and test-verified boundaries.

| Module | Role |
| --- | --- |
| Chronicle | Accepts events through the REST API and serves timelines, security metrics, and the production-state view from PostgreSQL. |
| Security | Logs Chronicle ingestion events asynchronously after commit. SBOM synchronization with Dependency-Track and CVE computation are planned. |
| Agents | Defines the boundary for future Spring AI orchestration for Scout, Maintenance, Verifier, and Feature Builder. |
| Chaos | Defines the boundary for future experiments and traffic triggers across Cloud Foundry foundations. |
| Identity | Defines the boundary for future GitHub OAuth2 sign-in. |
| GitHub | Verifies signed GitHub webhook deliveries and records releases, Dependabot alerts, and merged Dependabot upgrades in the Chronicle. |
| Dependency Track | Keeps OWASP Dependency-Track project versions aligned with what the Chronicle says is running in production by inactivating stale release versions. |
| Catalog | Resolves normalized domains to allowlisted repositories, build profiles, required checks, and publisher configurations, failing closed on unknown or disabled domains. |
| Jobs | Persists durable Software Factory jobs, unique request IDs, leases, cancellation state, and transition history in PostgreSQL. |
| Publisher | Verifies clean-checkout patches, enforces global and per-project pause switches, brokers repository-scoped GitHub App tokens, and enforces one commit and one PR per job. |
| Delivery | Binds independent PR checks to base and head SHAs, serializes merges per repository, tracks existing GitHub Actions site deployments, runs smoke checks, and coordinates recovery. |
| Intake | Exposes authenticated HTTP (`/api/v1/factory/**`) and Streamable HTTP MCP (`POST /mcp`) operations with per-project read/write authorization, redacted diffs, durable evidence, and idempotent no-op repeat detection. |
| Reconcile | Records sanitized `FACTORY` Chronicle outcomes, reconciles GitHub Project status from durable evidence across duplicate, missed, and out-of-order events, reports stale work, and replays outcomes from checkpoints. |
| Dispatch | Runs a transactional PostgreSQL outbox with durable deduplication, bounded retry limits, dead-letter handling, worker-loss lease reclamation, broker isolation enforcement, and direct dispatch fallback alongside RabbitMQ. |
| Scheduler | Prioritizes incidents, security patches, explicit requests, and small improvements under bounded concurrency, GPU, retry, and per-repository change limits with quarantine, pause controls, and cost/intervention telemetry. |

Flyway manages the PostgreSQL schema from V1 through V12: [Chronicle events](src/main/resources/db/migration/V1__create_chronicle_events.sql), [release category](src/main/resources/db/migration/V2__add_release_category.sql), [Dependency-Track audit](src/main/resources/db/migration/V3__create_dtrack_reconcile_audit.sql), [LATEST audit action](src/main/resources/db/migration/V4__allow_latest_audit_action.sql), [durable factory jobs](src/main/resources/db/migration/V5__create_factory_jobs.sql), [publisher pause and publication records](src/main/resources/db/migration/V6__create_factory_publications.sql), [PR verification, merge locks, and site deliveries](src/main/resources/db/migration/V7__create_factory_deliveries.sql), [conversational intake metadata and diffs](src/main/resources/db/migration/V8__create_factory_intake.sql), [factory Chronicle category](src/main/resources/db/migration/V9__add_factory_chronicle_category.sql), [outcome records, reconciliation state, and replay checkpoints](src/main/resources/db/migration/V10__create_factory_reconciliation.sql), [transactional specialist dispatch outbox and deduplication](src/main/resources/db/migration/V11__create_factory_dispatch_outbox.sql), and [prioritized continuous work queue and repository quarantine](src/main/resources/db/migration/V12__create_factory_scheduler.sql). The event envelope uses relational columns, and each category stores a typed payload in PostgreSQL JSONB. Spring Modulith maintains a JDBC event publication registry for asynchronous listeners. Spring Boot Actuator exposes `/actuator/health`, `/actuator/info`, `/actuator/modulith`, and `/actuator/sbom/application`.

## What does the Chronicle REST API expose?

| Method and path | What it does |
| --- | --- |
| `POST /api/v1/events` | Ingests a Chronicle event using the `X-Chronicle-Key` header. |
| `POST /api/v1/webhooks/github` | Receives GitHub webhook deliveries signed with `GITHUB_WEBHOOK_SECRET`. |
| `GET /api/v1/events` | Lists events across domains. Pass `domain` to filter the master timeline. |
| `GET /api/v1/domains/{domain}/events` | Lists events for a single domain. |
| `GET /api/v1/metrics/security` | Returns `avoided`, `patched`, `detected`, `prOpened`, and `averagePublishToPatchSeconds`. |
| `GET /api/v1/factory/projects` | Lists allowlisted factory projects visible to the authenticated caller (`Authorization: Bearer` or `X-Factory-Token`). |
| `POST /api/v1/factory/jobs` | Submits a durable factory job and handles idempotent no-op repeats. |
| `GET /api/v1/factory/jobs` | Lists recent authorized jobs, optionally filtered by `domain` and `limit`. |
| `GET /api/v1/factory/jobs/{jobId}` | Returns durable job, publication, and delivery status. |
| `GET /api/v1/factory/jobs/{jobId}/diff` | Returns the secret-redacted unified diff and modified paths. |
| `GET /api/v1/factory/jobs/{jobId}/evidence` | Returns transitions, SHA-bound checks, publication, and delivery evidence. |
| `POST /api/v1/factory/jobs/{jobId}/cancel` | Requests idempotent cancellation for a queued or in-flight job. |
| `POST /mcp` | Exposes `factory_submit`, `factory_status`, `factory_projects`, `factory_diff`, `factory_evidence`, `factory_cancel`, and `factory_history` over authenticated Streamable HTTP JSON-RPC 2.0. |

Events use UUIDs or ULIDs and ISO 8601 timestamps. The eight event categories are `UPGRADE`, `SECURITY`, `RESTAGE`, `FEATURE`, `CHAOS`, `LAUNCH`, `RELEASE`, and `FACTORY`. The envelope's `category` selects the schema for its `details` JSONB payload.

Both timeline endpoints accept these query parameters:

| Parameter | Meaning |
| --- | --- |
| `category` | One of the seven event categories. |
| `since` | ISO 8601 instant, inclusive. Must be at or before `until`. |
| `until` | ISO 8601 instant, exclusive. |
| `limit` | Page size from 1 to 200. Defaults to 50. |
| `cursor` | The `nextCursor` value from the previous page. |

Results are ordered by timestamp and ID, newest first. To fetch the next page, pass `nextCursor` back as `cursor` with the same filters.

## How do I run Chronicle locally?

Install Java 25 and Maven, and start Docker with Docker Compose. From the project root, Spring Boot uses [compose.yaml](compose.yaml) to start pgvector on PostgreSQL 16 and Grafana LGTM and discover their mapped ports automatically.

The ingestion key is any non-blank string you choose. Producers send it in the `X-Chronicle-Key` header, and the app compares it with `CHRONICLE_API_KEY`.

```sh
export CHRONICLE_API_KEY='<ingestion key>'
./mvnw spring-boot:run -Dspring-boot.run.profiles=otlp
```

The API listens on port 8080 by default; if that port is in use, set the `PORT` environment variable before starting the app. The `otlp` profile exports metrics, traces, and logs to the local OpenTelemetry collector, where you can inspect them in [Grafana](http://localhost:3000).

From another terminal, set the same ingestion key and run the [seed script](seed-events.sh). It submits six synthetic events with stable IDs for dashaun.group, and the two `curl` calls read them back.

```sh
export CHRONICLE_API_KEY='<ingestion key>'
./seed-events.sh
curl 'http://localhost:8080/api/v1/domains/dashaun.group/events'
curl 'http://localhost:8080/api/v1/metrics/security'
```

Set `CHRONICLE_BASE_URL` to the app URL if you run on a different port or host.

## How do I build and test dashaun-cloud-core?

```sh
./mvnw clean verify
```

The [`test` workflow](.github/workflows/test.yml) runs the suite on pull requests and on `main`. Advisor Cloud requires its result, because the PostgreSQL tests need Docker, and gives its temporary test copy a PostgreSQL service of its own (`.advisor-cloud.properties`).

The test suite verifies Spring Modulith module boundaries, all seven Jackson event payload schemas, GitHub webhook signature verification and event mapping, and Chronicle API queries against PostgreSQL with Testcontainers. It also generates Spring Modulith architecture diagrams and module documentation under `target/spring-modulith-docs`.

### How do I run the packaged JAR?

To run the packaged application against an existing PostgreSQL database, set the datasource and ingestion environment variables before startup. Use a database account with permission to create and migrate Flyway tables.

```sh
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/chronicle
export SPRING_DATASOURCE_USERNAME=chronicle
export SPRING_DATASOURCE_PASSWORD='<database password>'
export CHRONICLE_API_KEY='<ingestion key>'
java -jar target/dashaun-cloud-core.jar
```

## How do I deploy dashaun-cloud-core to Cloud Foundry?

Releases deploy to the `dashaun-cloud/prod` space on tetsube through [`.github/workflows/deploy.yml`](.github/workflows/deploy.yml), which runs after every successful release, or on demand with `gh workflow run deploy -f tag=vX.Y.Z`. It pushes the verified release JAR with the [Cloud Foundry manifest](manifest.yml) on a foundation with a Java buildpack that supports Java 25 (`BP_JAVA_VERSION: "25"`).

The database comes from a Cloud Foundry service binding. The manifest binds the PostgreSQL service instance `dashaun-cloud-core-db`, and [java-cfenv](https://github.com/pivotal-cf/java-cfenv) maps its `VCAP_SERVICES` credentials to `spring.datasource.*` at startup. Binding values take precedence over `SPRING_DATASOURCE_*` environment variables. Outside Cloud Foundry, java-cfenv does nothing. Create the service once per space, and set the ingestion key and webhook secret on the app:

```sh
cf create-service postgresql dev dashaun-cloud-core-db
cf set-env dashaun-cloud-core CHRONICLE_API_KEY "$CHRONICLE_API_KEY"
cf set-env dashaun-cloud-core GITHUB_WEBHOOK_SECRET "$GITHUB_WEBHOOK_SECRET"
```

Any bound service that java-cfenv recognizes as PostgreSQL works, which means its label, tags, or URI scheme say `postgresql` or `postgres`.

Set `SPRING_PROFILES_ACTIVE=otlp` and `OTEL_EXPORTER_OTLP_ENDPOINT` to your collector's HTTP base URL, for example `https://collector.example.com:4318`, to export metrics, traces, and logs to Grafana LGTM. The app also writes logs to stdout.

## How do I connect GitHub webhooks?

GitHub webhooks cannot send the `X-Chronicle-Key` header, so they use a dedicated signed endpoint. The app checks each delivery against its `X-Hub-Signature-256` HMAC signature, maps it to a Chronicle event, validates it, and ingests it. When `GITHUB_WEBHOOK_SECRET` is unset, the endpoint rejects every delivery.

1. Generate a secret, for example with `openssl rand -hex 32`, and set it as `GITHUB_WEBHOOK_SECRET` on the app.
2. In the GitHub organization or a single repository, open **Settings > Webhooks > Add webhook**. Set the payload URL to `https://<app route>/api/v1/webhooks/github`, the content type to `application/json`, and the secret to the same value.
3. Under **Let me select individual events**, select **Releases**, **Dependabot alerts**, and **Pull requests**.

| GitHub delivery | Chronicle event |
| --- | --- |
| `release` with action `published` | `RELEASE` with the version (the tag without a leading `v`), the tag, the pre-release flag, the release URL, and the URL of the `.cdx.json` asset. |
| `dependabot_alert` with action `created`, `reopened`, `auto_reopened`, or `reintroduced` | `SECURITY` with status `DETECTED`. |
| `dependabot_alert` with action `fixed` | `SECURITY` with status `PATCHED`, and `resolvedAt` set to the fix time. |
| `dependabot_alert` dismissed as `not_used` or `inaccurate` | `SECURITY` with status `AVOIDED`. Other dismissal reasons are not recorded. |
| Merged `pull_request` from `dependabot[bot]` titled "Bump X from A to B" | `UPGRADE`, with the track taken from the new version (`-M1` is a milestone, `-RC1` a release candidate). Grouped updates are not recorded. |

Every other delivery, including `ping`, returns 204 and records nothing. In the GitHub delivery log, 201 means a new event, 200 a duplicate, 401 a bad signature, and 400 a malformed payload. Event IDs are derived from the underlying event, such as the release ID, so a redelivery or duplicate delivery across organization and repository webhooks is stored once.

Events from private repositories are always stored with `GITHUB_AUTH` visibility. Open Dependabot findings use `GITHUB_AUTH` visibility in every repository so the public timeline never advertises unpatched vulnerabilities. Fixed and avoided findings in public repositories use `PUBLIC` visibility.

The Chronicle domain comes from `chronicle.github.domains`, looked up first by `owner/repo` and then by owner. Repositories without a mapping use `CHRONICLE_GITHUB_DEFAULT_DOMAIN`, which defaults to `dashaun.cloud`. Map keys that contain a slash need brackets:

```yaml
chronicle:
  github:
    domains:
      "[dashaun-group/site]": dashaun.group
      "[dashaun-cc]": dashaun.cc
```

On Cloud Foundry, you can set the same map through `SPRING_APPLICATION_JSON`, for example `{"chronicle":{"github":{"domains":{"dashaun-cc":"dashaun.cc"}}}}`.

## How do releases and SLSA Build Level 3 provenance work?

The project version comes from git through the [maven-git-versioning-extension](https://github.com/qoomon/maven-git-versioning-extension), configured in [.mvn/maven-git-versioning-extension.xml](.mvn/maven-git-versioning-extension.xml). The `<version>` in `pom.xml` is a fallback for builds outside a git checkout.

| Checkout | Version |
| --- | --- |
| Tag `v1.2.3` | `1.2.3` |
| `main` after `v1.2.3` | `1.2.4-SNAPSHOT` |
| Branch `feature/x` after `v1.2.3` | `1.2.3-feature-x-SNAPSHOT` |

Advisor Promote creates the next patch tag after verifying the default-branch commit. The tag runs the [release workflow](.github/workflows/release.yml). A successful release runs [deploy](.github/workflows/deploy.yml) through the verified Cloud Foundry workflow at `v1.3`. The current target is the `dashaun-cloud` organization and `prod` space.

The release workflow delegates to the central isolated SLSA Build Level 3 reusable workflow (`dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml@v1.2`). Build, attestation, publishing, and verification run on separate ephemeral GitHub-hosted runners with pinned action SHAs and no shared Maven cache:

1. **Build (`contents: read` only):** Joins the tailnet with `tailscale/github-action` (`tag:ci`), verifies the Maven version matches the tag, runs `./mvnw clean verify` against the private Nexus mirror (URL from the `NEXUS_URL` org secret), checks that the CycloneDX SBOM reports the exact version and matches `META-INF/sbom/application.cdx.json` inside the JAR, and uploads the staged bundle.
2. **Attest (`id-token: write`, `attestations: write`, no repo code executed):** Verifies the JAR SHA-256 digest and signs both the SLSA build provenance attestation and CycloneDX SBOM attestation with Sigstore.
3. **Publish (`contents: write`, no repo code executed):** Deploys the attested JAR privately to `maven-releases` on tetsube Nexus (`cloud.dashaun:dashaun-cloud-core:<version>`), publishes only the CycloneDX SBOM (`dashaun-cloud-core-<version>.cdx.json`), any `vex/*.vex.json` files, the Sigstore provenance bundle (`.provenance.intoto.jsonl`), and `SHA256SUMS` to the public GitHub Release, and submits the SBOM to OWASP Dependency-Track as `dashaun-cloud-core`. The executable JAR is never attached to the public GitHub Release.
4. **Verify (`contents: read`, `attestations: read`):** Confirms the public GitHub Release contains no `.jar` asset, fetches the JAR from tetsube Nexus, and verifies both attestations against the central reusable signer workflow on GitHub-hosted runners.

To rebuild an existing tag before it has been deployed to `maven-releases` (which uses `ALLOW_ONCE`), trigger the workflow from the **Actions** tab with **Run workflow**. Select the release tag as the workflow ref and provide the same tag as the input. To redeploy an existing artifact, run `gh workflow run deploy -f tag=vX.Y.Z`.

The git versioning extension rewrites POM versions during every Maven run, which causes Spring Application Advisor's `upgrade-plan apply` to discard its edits. Set `VERSIONING_DISABLE=true` to disable the extension for a single Maven invocation when testing with Application Advisor.

### How do I verify a release?

For an independent check, verify a released JAR with `scripts/verify-provenance.sh`. Production deployment runs through the verified workflow. The script accepts a tag (which downloads the JAR from Nexus over the tailnet) or a local JAR path, and verifies both SLSA build provenance and the CycloneDX SBOM attestation against `dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml` on GitHub-hosted runners:

```sh
scripts/verify-provenance.sh v0.1.1
scripts/verify-provenance.sh ~/Downloads/dashaun-cloud-core-0.1.1.jar
```

Run `gh auth login` first. Set `NEXUS_URL` or `NEXUS_RELEASE_REPO` if your Nexus host or repository differs from `http://tetsube:8081` and `maven-releases`. To verify a downloaded JAR manually:

```sh
curl -fsSLO http://tetsube:8081/repository/maven-releases/cloud/dashaun/dashaun-cloud-core/0.1.1/dashaun-cloud-core-0.1.1.jar
gh attestation verify dashaun-cloud-core-0.1.1.jar \
  --repo dashaun-cloud/dashaun-cloud-core \
  --signer-workflow dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml \
  --deny-self-hosted-runners
gh attestation verify dashaun-cloud-core-0.1.1.jar \
  --repo dashaun-cloud/dashaun-cloud-core \
  --signer-workflow dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml \
  --deny-self-hosted-runners \
  --predicate-type https://cyclonedx.org/bom
```

### What secrets and permissions does the release workflow use?

Organization or repository secrets used by the release workflow:

| Secret | Purpose |
| --- | --- |
| `TS_OAUTH_CLIENT_ID` | Tailscale OAuth client ID with `auth_keys` scope and `tag:ci`. |
| `TS_OAUTH_SECRET` | Tailscale OAuth client secret (Tailscale ACL must allow `tag:ci` to reach `tetsube:8081`). |
| `NEXUS_DEPLOY_USERNAME` | Least-privilege Nexus user (`ci-deploy`) allowed to publish to `maven-releases`. |
| `NEXUS_DEPLOY_PASSWORD` | Password for the Nexus deploy user. |
| `DTRACK_API_KEY` | Optional OWASP Dependency-Track API key with `BOM_UPLOAD` and `PROJECT_CREATION_UPLOAD` permissions. Set an Actions variable named `DTRACK_URL` to override the default endpoint `https://dependencytrack.dashaun.cloud`. |

The workflow sets `permissions: {}` at the top level and grants these permissions only to the reusable release call:

| Permission | Purpose |
| --- | --- |
| `contents: write` | Creates the GitHub Release and uploads SBOM, VEX, provenance, and checksum assets. |
| `id-token: write` | Requests the OIDC token that Sigstore uses to sign attestations. |
| `attestations: write` | Stores signed SLSA provenance and SBOM attestations on the repository. |
| `packages: write` | Required by the shared reusable workflow interface when optional OCI publishing is enabled. |

### About the SLSA badge

The `SLSA Build Level 3` badge at the top of this README is a static shields.io label because the SLSA project does not publish a live verification badge. To verify SLSA Level 3 provenance for a specific release artifact, run `scripts/verify-provenance.sh` against the signed provenance bundle or inspect the Verified status attached by GitHub Artifact Attestations on the release assets.

## Frequently asked questions

### What happens if I submit the same Chronicle event twice?

The first submission returns HTTP 201. A subsequent submission with an existing event ID returns HTTP 200 and preserves the original record. Only the original insert publishes a `ChronicleEventIngested` application event.

### Who can read Chronicle events?

Anonymous requests can read events with `PUBLIC` visibility. Events with `GITHUB_AUTH` visibility require an authenticated servlet principal, and the Identity module is reserved for future GitHub OAuth2 integration. The `X-Chronicle-Key` header grants write access only, and leaving `CHRONICLE_API_KEY` unset disables ingestion.

### How does Chronicle calculate security metrics?

Chronicle counts visible avoided and patched events. To count open findings, it uses the latest visible status for each combination of domain, repository, CVE, and affected artifact. Average publish-to-patch time is reported in seconds using visible patch events with valid timestamps, returning `null` when no patch event qualifies.

### Where can I find the CycloneDX SBOM?

The executable JAR embeds the CycloneDX software bill of materials at `META-INF/sbom/application.cdx.json`. A running app serves it at `GET /actuator/sbom/application`, every GitHub Release attaches it as `dashaun-cloud-core-<version>.cdx.json`, and the release workflow uploads it to OWASP Dependency-Track.

### How are dashaun-cloud-core releases verified?

Every release JAR is built on an isolated GitHub-hosted runner by `dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml`, signed with Sigstore for SLSA Build Level 3 provenance and CycloneDX SBOM attestation, and published privately to tetsube Nexus. Run `scripts/verify-provenance.sh <tag>` before deploying to verify both attestations against the central signer workflow.

### How does the Dependency-Track reconciler work?

Every release uploads its SBOM to OWASP Dependency-Track as a new project version, and Dependency-Track keeps those version rows forever, so the vulnerability views accumulate findings from versions that are no longer running. The Dependency Track module retires the versions the Chronicle proves are gone from production.

A version is stale only when the Chronicle shows deployment evidence for the repository and, for every foundation, the version is neither the deployed one nor released after that foundation's latest deployment. Rollbacks, in-flight releases, and repositories without any `DEPLOYED` LAUNCH event are never touched, and a version with no RELEASE event is never touched either.

The reconciler reacts to `DEPLOYED` LAUNCH events, sweeps every 5 minutes and once at startup, and processes one repository at a time. Stale versions are recorded in the `dtrack_reconcile_audit` table with the production version, foundation, and the reason, then inactivated in Dependency-Track (`active=false`) so their findings leave the default views while history stays intact. Set `dtrack.reconcile.action` to `DELETE` to remove the project rows instead.

The same sweep keeps the `isLatest` flag honest: the version the newest `DEPLOYED` launch reports gets the flag, and any other version that still carries it loses it. Those corrections land in the audit table as `LATEST` rows.

| Environment variable | Property | Default | Meaning |
| --- | --- | --- | --- |
| `DTRACK_URL` | `dtrack.url` | `https://dependencytrack.dashaun.cloud` | Dependency-Track base URL |
| `DTRACK_RECONCILE_API_KEY` | `dtrack.api-key` | unset | API key of the reconciler team; leave unset to disable client calls |
| `DTRACK_RECONCILE_ENABLED` | `dtrack.reconcile.enabled` | `false` | Master switch for the reconciler |
| `DTRACK_RECONCILE_DRY_RUN` | `dtrack.reconcile.dry-run` | `true` | Record decisions and audit rows without touching Dependency-Track |
| `DTRACK_RECONCILE_ACTION` | `dtrack.reconcile.action` | `INACTIVATE` | `INACTIVATE` or `DELETE` for stale versions |
| `DTRACK_RECONCILE_INTERVAL` | `dtrack.reconcile.interval` | `5m` | Time between sweeps |

Enable it on Cloud Foundry with `cf set-env dashaun-cloud-core DTRACK_RECONCILE_API_KEY <key>` and `cf set-env dashaun-cloud-core DTRACK_RECONCILE_ENABLED true`, then restart. `set-env` values survive pushes, and toggles apply on restart without a redeploy. Keep `DTRACK_RECONCILE_DRY_RUN` at its default for the first run and review the audit table before turning it off. The reconciler API key belongs to a dedicated Dependency-Track team with only `VIEW_PORTFOLIO`, `PORTFOLIO_ACCESS_CONTROL_BYPASS`, and `PORTFOLIO_MANAGEMENT_UPDATE` permissions, and the same key is stored as the `DTRACK_RECONCILE_API_KEY` repository secret for local runs.

## License

dashaun-cloud-core is licensed under the [Apache License 2.0](LICENSE).

## Links

- [dashaun.cloud Software Factory](https://dashaun.cloud)
- [Advisor Cloud](https://github.com/dashaun-cloud/advisor-cloud)
- [sso-edge](https://github.com/dashaun-cloud/sso-edge)
- [SLSA Build Level 3 specification](https://slsa.dev/spec/v1.0/levels)
- [Spring Modulith reference](https://docs.spring.io/spring-modulith/reference/)
