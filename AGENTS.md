# dashaun-cloud-core

- Goal: Deliver the Software Factory's single deployable Spring Modulith backend for dashaun.cloud, covering Chronicle, Dependency-Track reconciliation, project catalog, durable jobs, isolated publisher verification, site delivery tracking, authenticated HTTP/MCP intake, Chronicle/GitHub status reconciliation, bounded RabbitMQ/direct specialist dispatch, and prioritized continuous scheduling.
- Audience: Software Factory event producers, orchestrators, the dashaun.cloud timeline UI, and module maintainers.
- Definition of done: Verified Spring Modulith boundaries (`ModularityTests`), PostgreSQL Flyway migrations and Testcontainers tests, Chronicle REST API, sample events, and Cloud Foundry manifest.
- Deadline: No separate date specified in the project brief.
- Stack: Java 25, Maven, Spring Boot 4.2.1.1, Spring Modulith 2.2.0, PostgreSQL, Flyway, and Cloud Foundry.
- Autonomy: Implement and verify backend changes through pull requests and GitHub Actions (`test.yml`, CodeQL, Advisor verification). Agents deploy releases without human approval through `.github/workflows/deploy.yml` (central `cf-deploy-verified.yml`) to tetsube `dashaun-cloud/prod` when tagged. Keep factory checkouts off laptops.
