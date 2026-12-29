# ADR 0003 · Tau coding agent

Status: Deferred to comparison after the OpenCode ACP pilot. See [field notes](../experiments/001-opencode-acp.md).

## Decision

Run Tau as a bounded CLI child process.

## Alternatives and consequences

Embedding the editor in the orchestrator exposes its privileges. Verify unattended behavior before activation.
