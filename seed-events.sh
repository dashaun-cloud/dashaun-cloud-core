#!/usr/bin/env bash
set -euo pipefail

: "${CHRONICLE_API_KEY:?Set CHRONICLE_API_KEY to the ingestion key}"
base_url="${CHRONICLE_BASE_URL:-http://localhost:8080}"

submit() {
    curl --silent --show-error --fail-with-body --output /dev/stderr \
        --write-out '%{http_code}\n' \
        --header "X-Chronicle-Key: ${CHRONICLE_API_KEY}" \
        --header 'Content-Type: application/json' \
        --data-binary @- "${base_url%/}/api/v1/events"
}

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb01",
  "timestamp": "2026-12-01T14:00:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "LAUNCH",
  "summary": "Sample launch of the dashaun.group site",
  "visibility": "PUBLIC",
  "source": "manual",
  "details": {
    "event": "Site goes live", "foundation": "homelab", "initialBootVersion": "4.1.0",
    "initialJvmVersion": "25", "liveUrl": "https://dashaun.group"
  }
}
JSON

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb02",
  "timestamp": "2026-12-02T14:00:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "UPGRADE",
  "summary": "Sample upgrade to Spring Boot 4.2.0",
  "visibility": "PUBLIC",
  "source": "advisor-loop",
  "details": {
    "component": "spring-boot", "artifact": "org.springframework.boot:spring-boot",
    "fromVersion": "4.1.0", "toVersion": "4.2.0", "track": "GA", "prUrl": null
  }
}
JSON

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb03",
  "timestamp": "2026-12-03T14:15:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "SECURITY",
  "summary": "Sample finding detected in a dependency",
  "visibility": "PUBLIC",
  "source": "advisor-loop-dependencytrack",
  "details": {
    "cveId": "CVE-SAMPLE-0001", "severity": "HIGH", "status": "DETECTED",
    "publishedAt": "2026-12-03T14:00:00Z", "resolvedAt": null, "affectedArtifact": "example:sample",
    "runningVersion": "1.0.0", "sbomRef": "urn:sbom:sample:1"
  }
}
JSON

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb04",
  "timestamp": "2026-12-03T15:00:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "SECURITY",
  "summary": "Sample dependency patch deployed",
  "visibility": "PUBLIC",
  "source": "advisor-verify",
  "details": {
    "cveId": "CVE-SAMPLE-0001", "severity": "HIGH", "status": "PATCHED",
    "publishedAt": "2026-12-03T14:00:00Z", "resolvedAt": "2026-12-03T15:00:00Z",
    "affectedArtifact": "example:sample", "runningVersion": "1.0.1", "sbomRef": "urn:sbom:sample:2"
  }
}
JSON

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb05",
  "timestamp": "2026-12-04T14:00:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "RESTAGE",
  "summary": "Sample restage after a Java buildpack update",
  "visibility": "PUBLIC",
  "source": "manual",
  "details": {
    "foundation": "homelab", "trigger": "BUILDPACK_UPDATE", "oldBuildpack": "5.0", "newBuildpack": "5.1",
    "downtimeMs": 0
  }
}
JSON

submit <<'JSON'
{
  "id": "e2dfb0eb-a4bd-44f9-b93f-02eb11b0fb06",
  "timestamp": "2026-12-05T14:00:00Z",
  "domain": "dashaun.group",
  "repo": "dashaun-group/site",
  "category": "RELEASE",
  "summary": "Sample release of dashaun-group/site 1.0.0",
  "visibility": "PUBLIC",
  "source": "manual",
  "details": {
    "version": "1.0.0", "tag": "v1.0.0", "prerelease": false,
    "releaseUrl": "https://github.com/dashaun-group/site/releases/tag/v1.0.0",
    "sbomUrl": "https://github.com/dashaun-group/site/releases/download/v1.0.0/site-1.0.0.cdx.json"
  }
}
JSON
