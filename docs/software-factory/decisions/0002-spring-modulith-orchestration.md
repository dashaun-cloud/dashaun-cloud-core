# ADR 0002 · Spring Modulith orchestration

Status: Accepted

## Decision

Use `dashaun-cloud-core` as the orchestration JVM and keep Chronicle a separate module. Add focused Spring Modulith modules (`catalog`, `jobs`, `publisher`, and `delivery`) with explicit `allowedDependencies`, Flyway migrations (`V5` through `V7`), PostgreSQL Testcontainers integration suites, and compile-time boundary enforcement in `ModularityTests`.

## Alternatives and consequences

One service per specialist adds deployment work. Shared orchestration requires module tests and separate Cloud Foundry execution processes for untrusted coding tasks and trusted PR publishing.
