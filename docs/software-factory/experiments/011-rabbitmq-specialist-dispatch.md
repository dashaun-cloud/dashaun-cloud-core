# Factory 003 F12: bounded specialist dispatch through RabbitMQ with direct fallback

December 29, 2026 · [Factory 003](../milestones/003-continuous-improvement.md) · F12 (`dashaun-cloud/dashaun-cloud-core#17`)

Factory 003 F12 adds the `dispatch` Spring Modulith module to `dashaun-cloud-core`, combining a transactional PostgreSQL outbox, durable deduplication, bounded retry limits, dead-letter queue handling, worker-loss lease reclamation and replay, strict broker isolation enforcement, and automatic direct dispatch fallback.

## Broker isolation audit on Tetsube

Before reusing the existing Cloud Foundry `rabbitmq` marketplace offering on Tetsube, we inspected both `cf marketplace` / `cf services` in `dashaun-cloud/factory` and `dashaun-cloud/opencode` and the `dashaun-ai/musubi` broker source (`MusubiServiceInstanceService` and `MusubiServiceBindingService`):

- Unlike `musubi`'s `postgresql` offering (which provisions per-instance databases and roles stored in Vault), `musubi`'s `rabbitmq dev` offering hands out static shared credentials (`kansei` administrator on vhost `/`) pointing to `kansei-rabbitmq`, which also serves `kansei.omote` and `sashizu.config`.
- Neither `dashaun-cloud/factory` nor `dashaun-cloud/opencode` currently has a bound RabbitMQ instance.
- **Decision:** Do not bind `musubi`'s shared `rabbitmq dev` offering to Factory applications. Keep `factory.dispatch.broker.enabled=false` and `management.health.rabbit.enabled=false` by default in `application.yml` so production and `advisor-cloud/verify` stay healthy in direct dispatch mode until a dedicated `/factory` vhost and least-privilege non-administrator user (or dedicated broker) are provisioned.
- **Code enforcement:** `BrokerIsolationPolicy` rejects blank or `/` vhosts and shared usernames (`guest`, `kansei`, `admin`, `root`) whenever `factory.dispatch.broker.require-isolated-vhost=true` (default). When isolation fails or the broker is unavailable, `FactoryDispatchService.flushOutbox` falls back cleanly to `DIRECT` mode using the same PostgreSQL deduplication ledger so no duplicate work executes.

## Architecture and Spring Boot 4.2 notes

- **Spring Boot 4.2 RabbitMQ starter:** In Spring Boot 4.2.1.1, `spring-boot-starter-amqp` targets generic AMQP 1.0, whereas RabbitMQ AMQP 0-9-1 (`RabbitTemplate`, `@RabbitListener`, `ConnectionFactory`) lives in `spring-boot-starter-rabbitmq`.
- **Spring Modulith boundary:** `cloud.dashaun.core.dispatch` declares `allowedDependencies = { "catalog", "jobs" }`. `ModularityTests` verifies all 14 modules.
- **Schema (`V11__create_factory_dispatch_outbox.sql`):**
  - `factory_dispatch_outbox` stores durable specialist requests (`PLANNER`, `CODER`, `TESTER`, `REVIEWER`), versioned event types, correlation IDs, dispatch mode (`RABBITMQ` or `DIRECT`), bounded `attempts`/`max_attempts`, worker leases (`worker_id`, `lease_expires_at`), `next_attempt_at`, and `last_error`.
  - `factory_dispatch_dedupe` enforces single completion per `dedupe_key` across both RabbitMQ redeliveries and direct fallback paths.
- **RabbitMQ topology (`RabbitDispatchAdapter`):** Activated only when `factory.dispatch.broker.enabled=true`. Declares durable `TopicExchange` `factory.specialist.exchange`, durable `Queue` `factory.specialist.work` (`x-dead-letter-exchange=factory.specialist.dlx`, `x-dead-letter-routing-key=factory.specialist.dlq`), durable `DirectExchange` `factory.specialist.dlx`, and durable `Queue` `factory.specialist.dlq`.

## Verification evidence

All changes landed in sequential pull requests verified by `test.yml` (76 PostgreSQL, RabbitMQ 4.x Testcontainers, and Spring Modulith tests), CodeQL, and `advisor-cloud/verify`:

| PR | Merge revision | Scope |
| --- | --- | --- |
| [#43](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/43) | `c9d6c3f883c715532e76b5203248c651fd3cf13e` | Add Testcontainers RabbitMQ and safe disabled RabbitMQ defaults in `application.yml`. |
| [#44](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/44) | `30d9b6a5bb95741d9f3689a5960dfe7ed3a5fce7` | Add `dispatch` module public contracts (`FactoryDispatcher`, `DispatchMessage`, `SpecialistRole`, `SpecialistExecutor`, `BrokerIsolationException`) and update `ModularityTests` to 14 modules. |
| [#45](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/45) | `480633473a122b0c918efc8608574521eb58ab61` | Switch to `spring-boot-starter-rabbitmq` and implement `V11` outbox/dedupe schema, `BrokerIsolationPolicy`, `DispatchStore`, `FactoryDispatchService`, and `RabbitDispatchAdapter`. |
| [#46](https://github.com/dashaun-cloud/dashaun-cloud-core/pull/46) | `40095a69085a795e0a68f16befdfb8621f04e41a` | Add `FactoryDispatchTests` and `FactoryRabbitDispatchTests` (CI run `52653966427`, 76 tests passing). |

Key verified scenarios in `FactoryDispatchTests` and `FactoryRabbitDispatchTests`:

- **Real RabbitMQ 4.x isolated vhost:** Booted `rabbitmq:4-alpine` with dedicated vhost `/factory` and user `factory-dispatcher`, verified outbox publish -> AMQP consumer execution -> durable deduplication (`DEDUPLICATED` on redelivery with zero duplicate work).
- **Bounded retries and real DLQ:** Verified transient failures schedule `RETRY_SCHEDULED` up to `maxAttempts`, exhausting the budget marks `DEAD_LETTERED` and routes the dead-letter payload to `factory.specialist.dlq`, and `replayDeadLettered` grants bounded recovery attempts.
- **Worker loss and replay:** Simulated a crashed worker leaving an expired `IN_FLIGHT` lease, reclaimed it via `reclaimExpiredLeases`, and replayed cleanly to `COMPLETED`.
- **Broker isolation refusal and direct fallback:** Booted a context targeting shared vhost `/` and user `kansei`; `BrokerIsolationPolicy` rejected broker reuse, `flushOutbox` automatically executed via `DIRECT` fallback, and subsequent RabbitMQ worker processing returned `DEDUPLICATED` with zero duplicate work.

## Rollback and cleanup

- No RabbitMQ service instance was created on Tetsube, no production release tag was cut, and `factory.dispatch.broker.enabled` remains `false` by default.
- All temporary pull request branches were deleted after squash merge and no repository checkout was created on the laptop.
- Reverting the F12 merge commits on `main` removes the `dispatch` module cleanly without affecting prior tables.
