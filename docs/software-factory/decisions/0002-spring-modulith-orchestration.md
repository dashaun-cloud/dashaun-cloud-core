# ADR 0002 · Spring Modulith orchestration

Status: Proposed for the pilot

## Decision

Use Core as the orchestration JVM and keep Chronicle a separate module.

## Alternatives and consequences

One service per specialist adds deployment work. Shared orchestration requires module tests and separate execution processes.
