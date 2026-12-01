# CatalogX engineering rules

- Use Java 21, Gradle, Solon, the official MyBatis-Plus Solon plugin, Sa-Token and Flyway. Do not introduce Spring or another application framework without an explicit architectural decision.
- Keep `catalogx-spi` dependency-free. Keep Solon annotations, MyBatis entities, HTTP types and vendor SDKs out of `catalogx-core`.
- Native Solon Plugin metadata owns extension discovery/lifecycle. Provider interfaces remain plain Java. No reflection-driven second plugin container or hot-loading subsystem.
- Every workspace-scoped operation must verify the current actor and workspace membership on the server. UI visibility is not authorization. Upstream credentials must never reach browser code.
- Business mutations and their audit records must share one transaction. Check workspace, expected version and logical-delete state in mutation SQL.
- Never edit an applied Flyway migration. Add the next version. Never enable automatic schema cleaning.
- Update OpenAPI before changing public API models, then regenerate frontend types. Keep generated types checked in.
- New frontend work belongs under `apps/web/src/features/<feature>`. Query keys must include workspace identity where relevant; clear account-bound cache on logout.
- Advertise only implemented provider capabilities. Do not substitute fixtures for live connections in production code.
- Use JUnit and real temporary PostgreSQL for transaction, migration and access-boundary checks. Browser E2E runs only against an isolated local/test instance.
- Run the appropriate checks documented in CONTRIBUTING.md. Keep dependency versions and lockfiles consistent.
- Never print or commit `.env`, credentials, tokens, local logs, test artifacts or build outputs. Do not modify sibling upstream repositories as part of routine CatalogX changes.
- Do not assume a license for newly authored CatalogX code; product licensing is still to be decided.
