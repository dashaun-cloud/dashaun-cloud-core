# ADR 0004 · Event driven communication

Status: Accepted for Factory 001 (direct dispatch); RabbitMQ deferred to Factory 003

## Decision

Use durable PostgreSQL state, module events, and direct dispatch first. Introduce RabbitMQ in Factory 003 (F12) when multiple specialist consumers need independent scaling.

## Alternatives and consequences

An immediate broker adds operations before the execution path is proven. Later use versioned `factory.workspace.requested` and `factory.deployment.completed` events with correlation IDs, deduplication and bounded retries.
