# ADR 0001 · Cloud Foundry task execution

Status: Accepted

## Decision

Stage reusable checksummed ARM64 toolchains (`opencode_supply_arm64`, `hugo_supply_arm64`, and `java_buildpack`) and allocate one disposable CF task per assignment. Separate worker runtimes into dedicated spaces under `dashaun-cloud` (`opencode`, and future `codex`, `goose`, and `tau`) with a dedicated space-scoped dispatcher per runtime. Keep `factory` for coordination, probes, and the isolated `factory-pr-writer` app (`java_buildpack` only). Respect Tetsube's `2G` per-container disk ceiling and allocate at least `2G` memory to Hugo site builds.

## Alternatives and consequences

Persistent laptop checkouts conflict with remote operation. Tasks require explicit artifact retention, egress controls, and cleanup checks. Because Cloud Controller validates stateless UAA `cf` RS256 JWTs locally for 1200 seconds, immediate dispatcher revocation requires deleting the Cloud Controller space role first before rotating or revoking UAA tokens.
