# ADR 0004 · Event driven communication

Status: Proposed for the pilot

## Decision

Use durable module events and direct dispatch first. Introduce RabbitMQ when multiple consumers need independent scaling.

## Alternatives and consequences

An immediate broker adds operations before the execution path is proven. Later use versioned factory.workspace.requested and factory.deployment.completed events with correlation IDs, deduplication and bounded retries.
