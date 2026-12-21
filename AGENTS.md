# dashaun-cloud-core

- Goal: Deliver the Software Factory's single deployable modulith for dashaun.cloud, starting with an immutable cross-domain Chronicle.
- Audience: Software Factory event producers, the dashaun.cloud timeline UI, and maintainers of the future modules.
- Definition of done: Chronicle REST API, PostgreSQL schema, module boundaries and documentation, Jackson and PostgreSQL tests, sample events, and a Cloud Foundry manifest.
- Deadline: No separate date specified in the project brief.
- Stack: Java 25, Maven, Spring Boot 4.2.0, Spring Modulith 2.2.0, PostgreSQL, Flyway, and Cloud Foundry.
- Autonomy: Implement and verify the requested backend locally. Agents deploy releases without human approval through `.github/workflows/deploy.yml` (central `cf-deploy-verified.yml`) to tetsube `dashaun-cloud/prod`.
