# ADR 0003 · Tau coding agent

Status: Proposed for the pilot

## Decision

Run Tau as a bounded CLI child process.

## Alternatives and consequences

Embedding the editor in the orchestrator exposes its privileges. Verify unattended behavior before activation.
