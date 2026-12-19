# dashaun-cloud-core | Spring Modulith Software Factory

## The short version

dashaun-cloud-core is the Spring Modulith backend for the dashaun.cloud Software Factory. It records software changes in an immutable PostgreSQL timeline.

Chronicle is the event timeline API. It records dependency upgrades, security findings and fixes, Cloud Foundry restages, features, chaos experiments, and launches across domains such as dashaun.group, dashaun.cc, and dashaun.dev. The master timeline answers what changed across the factory. The per-domain timeline answers what changed for a specific site or environment.

## How is the Software Factory backend organized?

One Spring Boot application contains six Spring Modulith modules. The project uses Spring Boot 4.2.0, Spring Modulith 2.2.0, Java 25, Maven, Spring Data JDBC, PostgreSQL, Flyway, and JSpecify.

| Module | Role |
| --- | --- |
| Chronicle | Accepts events through the REST API and serves timelines and security metrics from PostgreSQL. |
| Security | Logs Chronicle ingestion events asynchronously after commit. SBOM synchronization with Dependency-Track and CVE computation are planned. |
| Agents | Defines the boundary for future Spring AI orchestration for Scout, Maintenance, Verifier, and Feature Builder. |
| Chaos | Defines the boundary for future experiments and traffic triggers across Cloud Foundry foundations. |
| Identity | Defines the boundary for future GitHub OAuth2 sign-in. |
| GitHub | Verifies signed GitHub webhook deliveries and records releases, Dependabot alerts, and merged Dependabot upgrades in the Chronicle. |

Flyway creates the [Chronicle event table](src/main/resources/db/migration/V1__create_chronicle_events.sql). The event envelope uses relational columns, and each category has a typed payload stored as PostgreSQL JSONB. Spring Modulith maintains a JDBC publication registry for asynchronous event listeners.

## How do I run Chronicle locally?

Install Java 25 and Maven, and start Docker with Docker Compose. From the project root, Spring Boot uses [compose.yaml](compose.yaml) to start pgvector on PostgreSQL 16 and Grafana LGTM and discover their mapped ports.

The ingestion key is any non-blank string you choose. Producers send it in the `X-Chronicle-Key` header, and the app compares it with `CHRONICLE_API_KEY`.

```sh
export CHRONICLE_API_KEY='<ingestion key>'
./mvnw spring-boot:run -Dspring-boot.run.profiles=otlp
```

The API listens on port 8080 by default; if that port is in use, set the `PORT` environment variable before starting the app. The OTLP profile sends metrics, traces, and logs to the local collector, and you can view them in [Grafana](http://localhost:3000).

From another terminal, set the same ingestion key and run the [seed script](seed-events.sh). It submits six synthetic events with stable IDs for dashaun.group, then the two `curl` calls read them back.

```sh
export CHRONICLE_API_KEY='<ingestion key>'
./seed-events.sh
curl 'http://localhost:8080/api/v1/domains/dashaun.group/events'
curl 'http://localhost:8080/api/v1/metrics/security'
```

Set `CHRONICLE_BASE_URL` to the app's URL if you use a different port or host.

## What does the Chronicle REST API expose?

| Method and path | What it does |
| --- | --- |
| `POST /api/v1/events` | Ingests a Chronicle event using the `X-Chronicle-Key` header. |
| `POST /api/v1/webhooks/github` | Receives GitHub webhook deliveries signed with `GITHUB_WEBHOOK_SECRET`. |
| `GET /api/v1/events` | Lists events across domains. Pass `domain` to filter the master timeline. |
| `GET /api/v1/domains/{domain}/events` | Lists events for a single domain. |
| `GET /api/v1/metrics/security` | Returns `avoided`, `patched`, `detected`, `prOpened`, and `averagePublishToPatchSeconds`. |

Events use UUIDs or ULIDs and ISO 8601 timestamps. The event categories are `UPGRADE`, `SECURITY`, `RESTAGE`, `FEATURE`, `CHAOS`, `LAUNCH`, and `RELEASE`. The envelope's `category` selects the schema for its `details` payload.

Both timeline endpoints accept these query parameters:

| Parameter | Meaning |
| --- | --- |
| `category` | One of the seven event categories. |
| `since` | ISO 8601 instant, inclusive. Must be at or before `until`. |
| `until` | ISO 8601 instant, exclusive. |
| `limit` | Page size from 1 to 200. Defaults to 50. |
| `cursor` | The `nextCursor` value from the previous page. |

Results are ordered by timestamp and ID, newest first. To get the next page, pass `nextCursor` back as `cursor` with the same filters.

## How do I build and test it?

```sh
./mvnw clean verify
```

The suite checks the module boundaries, all seven Jackson payload types, the GitHub webhook mappings, and API behavior against PostgreSQL with Testcontainers. It generates Spring Modulith diagrams and module documentation under `target/spring-modulith-docs`.

### Run the packaged JAR

To run the packaged application against an existing PostgreSQL database, set the datasource variables before startup. Use a database where the application can create and migrate its tables.

```sh
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/chronicle
export SPRING_DATASOURCE_USERNAME=chronicle
export SPRING_DATASOURCE_PASSWORD='<database password>'
export CHRONICLE_API_KEY='<ingestion key>'
java -jar target/dashaun-cloud-core.jar
```

## How do I cut a release?

The project version comes from git through the [maven-git-versioning-extension](https://github.com/qoomon/maven-git-versioning-extension), configured in [.mvn/maven-git-versioning-extension.xml](.mvn/maven-git-versioning-extension.xml). The `<version>` in `pom.xml` is only a fallback for builds outside a git checkout.

| Checkout | Version |
| --- | --- |
| Tag `v1.2.3` | `1.2.3` |
| `main` after `v1.2.3` | `1.2.4-SNAPSHOT` |
| Branch `feature/x` after `v1.2.3` | `1.2.3-feature-x-SNAPSHOT` |

To release, push a tag that starts with `v`:

```sh
git tag v1.2.3
git push origin v1.2.3
```

The [release workflow](.github/workflows/release.yml) delegates to the central isolated SLSA Build Level 3 reusable workflow (`dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml@v1`). Build, attestation, publishing, and verification run on separate ephemeral GitHub-hosted runners with pinned action SHAs and no shared Maven cache:

1. **Build (`contents: read` only):** Joins the tailnet with `tailscale/github-action` (`tag:ci`), verifies the Maven version matches the tag, runs `./mvnw clean verify` against the tetsube Nexus mirror (`100.126.251.110:8081`), checks that the CycloneDX SBOM reports the exact version and matches the copy embedded in the JAR, and uploads the staged bundle.
2. **Attest (`id-token: write`, `attestations: write`, no repo code executed):** Verifies the JAR SHA-256 digest and signs both the SLSA build provenance attestation and CycloneDX SBOM attestation with Sigstore.
3. **Publish (`contents: write`, no repo code executed):** Deploys the attested JAR privately to `maven-releases` on tetsube Nexus, creates a public GitHub Release with only the CycloneDX SBOM, any `vex/*.vex.json` files, the Sigstore provenance bundle (`.provenance.intoto.jsonl`), and `SHA256SUMS`, and uploads the SBOM to OWASP Dependency-Track when `DTRACK_API_KEY` is configured. The executable JAR is never attached to the public GitHub Release.
4. **Verify (`contents: read`, `attestations: read`):** Confirms the public GitHub Release contains no `.jar` asset, fetches the JAR from tetsube Nexus, and verifies both attestations against the central reusable signer workflow.

Required organization or repository secrets for releases:

| Secret | Purpose |
| --- | --- |
| `TS_OAUTH_CLIENT_ID` | Tailscale OAuth client ID with `auth_keys` scope and `tag:ci`. |
| `TS_OAUTH_SECRET` | Tailscale OAuth client secret (Tailscale ACL must allow `tag:ci` to reach `tetsube:8081`). |
| `NEXUS_DEPLOY_USERNAME` | Least-privilege Nexus user (`ci-deploy`) allowed to publish to `maven-releases`. |
| `NEXUS_DEPLOY_PASSWORD` | Password for the Nexus deploy user. |
| `DTRACK_API_KEY` | Optional OWASP Dependency-Track API key (override endpoint with `DTRACK_URL` variable). |

To rebuild a tag that already exists before it has been deployed to `maven-releases` (which uses `ALLOW_ONCE`), start the workflow from the **Actions** tab with **Run workflow** and enter the tag. The new assets and notes replace the ones on that release.

The extension rewrites POM versions during every Maven run, which makes Spring Application Advisor's `upgrade-plan apply` silently discard its changes. Setting `VERSIONING_DISABLE=true` turns the extension off for one run, so try that before running Advisor (not yet tested with Advisor itself).

### Supply chain and provenance

Each release JAR carries two SLSA Build Level 3 [GitHub Artifact Attestations](https://docs.github.com/en/actions/security-for-github-actions/using-artifact-attestations), signed with Sigstore by `dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml` and stored on this repository:

- SLSA build provenance, which records the commit, the tag, and the isolated reusable workflow run that built the JAR. The workflow also attaches the Sigstore bundle to the GitHub Release as `dashaun-cloud-core-<version>.provenance.intoto.jsonl`.
- An SBOM attestation that binds the CycloneDX SBOM to the JAR's digest, with predicate type `https://cyclonedx.org/bom`.

The public release attaches the SBOM as `dashaun-cloud-core-<version>.cdx.json` (the same file as `META-INF/sbom/application.cdx.json` inside the JAR, which the app serves at `/actuator/sbom/application`), any `vex/*.vex.json` files in the repository, the provenance bundle, and `SHA256SUMS`. The JAR itself is published privately to tetsube Nexus under `cloud.dashaun:dashaun-cloud-core:<version>` in `maven-releases`.

Verify a JAR from Nexus before you run `cf push`. The script accepts a local JAR path or a tag (which downloads the JAR from tetsube Nexus over the tailnet), and checks both attestations against the central reusable signer workflow on GitHub-hosted runners:

```sh
scripts/verify-provenance.sh v1.2.3
scripts/verify-provenance.sh ~/Downloads/dashaun-cloud-core-1.2.3.jar
```

It runs `gh` with your login, so `gh auth login` first. Set `NEXUS_URL` or `NEXUS_RELEASE_REPO` if your Nexus host or repository differs from `http://tetsube:8081` and `maven-releases`. To verify a downloaded JAR by hand:

```sh
curl -fsSLO http://tetsube:8081/repository/maven-releases/cloud/dashaun/dashaun-cloud-core/1.2.3/dashaun-cloud-core-1.2.3.jar
gh attestation verify dashaun-cloud-core-1.2.3.jar \
  --repo dashaun-cloud/dashaun-cloud-core \
  --signer-workflow dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml \
  --deny-self-hosted-runners
gh attestation verify dashaun-cloud-core-1.2.3.jar \
  --repo dashaun-cloud/dashaun-cloud-core \
  --signer-workflow dashaun-cloud/.github/.github/workflows/slsa-maven-release.yml \
  --deny-self-hosted-runners \
  --predicate-type https://cyclonedx.org/bom
```

The workflow's `verify` job joins the tailnet, confirms the public GitHub Release contains the SBOM and provenance bundle without any `.jar` asset, and verifies the JAR fetched from tetsube Nexus against the same policy.

The release job needs three permissions, set in the workflow rather than in repository settings:

| Permission | Why |
|---|---|
| `contents: write` | Creates the GitHub Release and uploads its assets. |
| `id-token: write` | Requests the OIDC token that Sigstore uses to sign the attestations. Without it, the attest steps fail. |
| `attestations: write` | Stores the signed attestations on the repository so `gh attestation verify` can find them. |

The workflow grants no permissions by default, and the `verify` job only reads contents and attestations. Artifact attestations work on public repositories on every plan; private repositories need GitHub Enterprise Cloud.

## How do I deploy to Cloud Foundry?

Build the executable JAR with Maven and use the [Cloud Foundry manifest](manifest.yml) on a foundation with a Java buildpack that supports Java 25. Set the datasource and ingestion key environment variables before starting the app.

```sh
cf push --no-start
cf set-env dashaun-cloud-core SPRING_DATASOURCE_URL "$SPRING_DATASOURCE_URL"
cf set-env dashaun-cloud-core SPRING_DATASOURCE_USERNAME "$SPRING_DATASOURCE_USERNAME"
cf set-env dashaun-cloud-core SPRING_DATASOURCE_PASSWORD "$SPRING_DATASOURCE_PASSWORD"
cf set-env dashaun-cloud-core CHRONICLE_API_KEY "$CHRONICLE_API_KEY"
cf set-env dashaun-cloud-core GITHUB_WEBHOOK_SECRET "$GITHUB_WEBHOOK_SECRET"
cf start dashaun-cloud-core
```

Set `SPRING_PROFILES_ACTIVE=otlp` and `OTEL_EXPORTER_OTLP_ENDPOINT` to your collector's HTTP base URL, for example `https://collector.example.com:4318`, to export metrics, traces, and logs to Grafana LGTM. The app also writes logs to stdout.

## How do I connect GitHub webhooks?

GitHub webhooks cannot send the `X-Chronicle-Key` header, so they use their own endpoint. The app checks each delivery against its `X-Hub-Signature-256` HMAC signature, maps it to a Chronicle event, validates it, and ingests it. When `GITHUB_WEBHOOK_SECRET` is unset, the endpoint rejects every delivery.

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

Every other delivery, including `ping`, returns 204 and records nothing. In the GitHub delivery log, 201 means a new event, 200 a duplicate, 401 a bad signature, and 400 a malformed payload. Event IDs are derived from what happened, such as the release ID, so a redelivery, or the same event arriving through both an organization and a repository webhook, is stored once.

Events from private repositories are always `GITHUB_AUTH`. Open Dependabot findings are `GITHUB_AUTH` in every repository, so the public timeline does not advertise unpatched vulnerabilities. Fixed and avoided findings in public repositories are `PUBLIC`.

The Chronicle domain comes from `chronicle.github.domains`, looked up first by `owner/repo` and then by owner. Repositories without a mapping use `CHRONICLE_GITHUB_DEFAULT_DOMAIN`, which defaults to `dashaun.cloud`. Map keys that contain a slash need brackets:

```yaml
chronicle:
  github:
    domains:
      "[dashaun-group/site]": dashaun.group
      "[dashaun-cc]": dashaun.cc
```

On Cloud Foundry, you can set the same map through `SPRING_APPLICATION_JSON`, for example `{"chronicle":{"github":{"domains":{"dashaun-cc":"dashaun.cc"}}}}`.

## Frequently asked questions

### What happens if I submit the same Chronicle event twice?

The first submission returns HTTP 201. A submission with an existing event ID returns HTTP 200 and preserves the original event. Only the original insert publishes a ChronicleEventIngested application event.

### Who can read Chronicle events?

Anonymous requests can read public events. Events with `GITHUB_AUTH` visibility require an authenticated servlet principal. The Identity module is reserved for future GitHub OAuth2 integration. The ingestion key grants write access only, and leaving the key unset disables ingestion.

### How does Chronicle calculate security metrics?

Chronicle counts visible avoided and patched events. To count open findings, it uses the latest visible status for each combination of domain, repository, CVE, and affected artifact. Average publish-to-patch time is reported in seconds using visible patch events with valid timestamps. The average is `null` when no patch event qualifies.

### Where can I find the CycloneDX SBOM?

The executable JAR includes the CycloneDX software bill of materials at `META-INF/sbom/application.cdx.json`. A running app serves it at `GET /actuator/sbom/application`.

## Links

- [dashaun.cloud Software Factory](https://dashaun.cloud)
- [Spring Modulith reference](https://docs.spring.io/spring-modulith/reference/)
