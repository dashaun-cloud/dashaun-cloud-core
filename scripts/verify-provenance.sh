#!/usr/bin/env bash
# Verifies the GitHub Artifact Attestations of a dashaun-cloud-core JAR before
# it is deployed: the SLSA build provenance and the CycloneDX SBOM attestation,
# both of which must come from this repository's release workflow on a
# GitHub-hosted runner.
#
# Usage:
#   scripts/verify-provenance.sh <path/to/dashaun-cloud-core-X.Y.Z.jar>
#   scripts/verify-provenance.sh <tag>      # downloads the JAR from that release, e.g. v1.2.3
#
# Needs the gh CLI, authenticated (gh auth login, or GH_TOKEN in CI).
# Exits non-zero if either attestation is missing or does not verify.
set -euo pipefail

OWNER="${OWNER:-dashaun-cloud}"
REPO="${REPO:-${OWNER}/dashaun-cloud-core}"
SIGNER_WORKFLOW="${REPO}/.github/workflows/release.yml"
CYCLONEDX_PREDICATE="https://cyclonedx.org/bom"

if [ "$#" -ne 1 ]; then
    echo "usage: $0 <jar-path | tag>" >&2
    exit 2
fi

target="$1"
if [ -f "${target}" ]; then
    jar="${target}"
else
    tag="${target}"
    version="${tag#v}"
    download_dir="$(mktemp -d)"
    trap 'rm -rf "${download_dir}"' EXIT
    echo "Downloading dashaun-cloud-core-${version}.jar from release ${tag} of ${REPO}"
    gh release download "${tag}" --repo "${REPO}" \
        --pattern "dashaun-cloud-core-${version}.jar" --dir "${download_dir}"
    jar="${download_dir}/dashaun-cloud-core-${version}.jar"
fi

common=(--owner "${OWNER}" --signer-workflow "${SIGNER_WORKFLOW}" --deny-self-hosted-runners)

echo "Verifying build provenance for ${jar}"
gh attestation verify "${jar}" "${common[@]}"

echo "Verifying CycloneDX SBOM attestation for ${jar}"
gh attestation verify "${jar}" "${common[@]}" --predicate-type "${CYCLONEDX_PREDICATE}"

echo "OK: ${jar} has verified provenance and SBOM attestations from ${SIGNER_WORKFLOW}"
