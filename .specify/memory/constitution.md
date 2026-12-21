# HPC Data Management Environment (HPC-DME) Constitution

HPC-DME is NCI's data management service: a REST API (`src/hpc-server`), web UI (`src/hpc-web`),
and CLI (`src/hpc-cli`) over iRODS, Oracle, and multiple storage/transfer back ends. This
constitution governs all Spec Kit features in this repository.

## Core Principles

### I. Layered Architecture & Module Boundaries

- Server requests MUST flow top-down: REST (`hpc-ws-rs-*`) → business services (`hpc-bus-service-*`)
  → application services (`hpc-app-service-*`) → DAO (`hpc-dao-*`) / integration
  (`hpc-integration-*`). New code MUST NOT call upward or skip a layer.
- Interfaces live in `*-api` modules; implementations live in `*-impl` modules.
- Business services orchestrate and map DTO ⇄ domain; application services own domain logic;
  DAOs own SQL; integration proxies own all calls to external systems.
- Scheduled jobs (`hpc-scheduler*`) MUST call business services, never DAOs or proxies directly.
- Client applications (`hpc-web`, `hpc-cli`, `utils/scripts`) sit outside these layers and use
  only the public REST API (see Principle VII).

Rationale: the layering keeps transport, orchestration, domain logic, and persistence independently
testable and replaceable.

### II. Contract-First, Backward-Compatible APIs

- REST request/response types and domain types are generated from XSDs. Changes MUST be made in
  the `.xsd`/`.xjb` sources, never in generated Java. Each model module has a fixed role:
  - `hpc-dto` (`gov.nih.nci.hpc.dto.*`): the external API contract. DTOs MUST be used only in the
    REST (`hpc-ws-rs-*`) and business service (`hpc-bus-service-*`) layers; business services
    map DTO ⇄ domain.
  - `hpc-domain-model` (`gov.nih.nci.hpc.domain.model`): internal entities for core code (business
    services, application services, DAO, integration). They MUST NOT be used in the REST layer or
    referenced by DTO schemas.
  - `hpc-domain-types` (`gov.nih.nci.hpc.domain.<area>`): shared data types (enums, value types)
    usable by every layer and imported by both DTO and domain-model schemas. Because DTOs expose
    them, changes to domain types are API contract changes and MUST follow the compatibility
    rules below.
- Changes to existing endpoints and DTOs MUST be backward compatible (additive, optional fields)
  because the web UI, CLI, and external user scripts depend on them. Breaking changes require a
  new endpoint version (e.g. `/v2/...`) and an explicit deprecation note in the spec.
- New endpoints follow the order: XSD/DTO → `hpc-ws-rs-api` interface → `hpc-ws-rs-impl` →
  bus service → app service/DAO → Spring wiring.

Rationale: HPC-DME has a long-lived external user base; silent contract changes break pipelines
we cannot see.

### III. Data Integrity & Schema Migrations

- Every Oracle schema change MUST ship with a script in
  `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/` for the target release,
  and the base DDL under `scripts/schema/` MUST be kept consistent.
- SQL MUST use bind parameters (`?`); user input MUST NOT be concatenated into SQL. Queries are
  declared as `private static final String` constants in the DAO implementation.
- Trino is read-only: no DDL or writes. Timestamp comparisons against Trino MUST account for
  `hpc.dao.trino.timezone`.
- Operations that change metadata in iRODS and state in Oracle MUST define the behavior on partial
  failure (rollback, retry, or reconciliation) in the plan.

Rationale: the system of record for scientific datasets cannot tolerate silent drift or loss.

### IV. Security & Secret Handling

- Credentials, tokens, keys, and passwords MUST NOT be committed. They come from runtime
  properties or a secrets manager (e.g. AWS Secrets Manager).
- Secrets and auth tokens MUST NOT be logged or returned in error messages. This includes indirect
  paths:
  - Exceptions from drivers, SDKs and parsers that can carry credential text (e.g. JDBC
    `SQLException`, JSON parse errors on a secret payload) MUST NOT be attached as a cause or have
    their message logged or returned. Report the exception class chain and non-secret codes
    (SQL state, vendor error code, AWS error code) instead.
  - Messages MUST NOT echo keys or values taken from a secret payload or other untrusted input that
    may contain secrets; report counts or the expected names instead.
  - Operator procedures and scripts MUST NOT put secret values on command lines, in shell history,
    in files outside a protected location, or in output, including unsalted hashes of them.
- Code MUST read or decrypt a secret only where it is used, and MUST validate secret and
  configuration values at startup through the same code path that consumes them (e.g. build the
  signing key the way the token code does). Failures stop the start-up with a message that names
  the setting but not its value.
- Configuration values MUST be trimmed and checked for unset placeholders (e.g. `< Configure Me >`)
  and against the target system's rules (allowed characters, length, format), with a message that
  names the property.
- Every new endpoint MUST enforce authentication and the existing authorization model
  (user roles, collection/data object permissions). Specs MUST state who may perform the action.
- Inputs MUST be validated at the start of service methods; failures raise `HpcException` with an
  appropriate `HpcErrorType`/`HpcRequestRejectReason`.
- New third-party dependencies MUST be justified in the plan and free of known critical CVEs.

Rationale: HPC-DME holds controlled-access research data within a federal environment.

### V. Verified Behavior (Testing)

- New or changed business/application service logic MUST have JUnit 5 + Mockito unit tests in the
  corresponding `*-impl` module (`@ExtendWith(MockitoExtension.class)`, `@Mock`, `@InjectMocks`).
- Bug fixes MUST include a regression test when the behavior is unit-testable; otherwise the spec
  MUST record the manual verification performed (e.g. on DEV).
- Every failure guarantee stated in the plan (fail closed, previous state kept, no partial update,
  retry after a failed attempt, no-op when unchanged, redaction) MUST have a unit test that
  triggers the failure and checks the guarantee. Redaction tests MUST check the whole exception
  chain (every message and cause), not only `getMessage()`.
- Spring XML test contexts MUST satisfy every `@Autowired` field of the beans they create,
  including concrete classes that are mocked.
- Every command written in a spec, plan, quickstart, task list or PR description (build, test,
  grep, curl, AWS CLI, SQL) MUST be run once as written before it is committed. In `src/hpc-server`,
  single-module runs use `mvn -pl <module> -am package -Dtest=<Test> -Dsurefire.failIfNoSpecifiedTests=false`
  (`test` and `compile` fail on a clean checkout because model modules unpack packaged jars).
- `mvn clean install` in `src/hpc-server` MUST pass before a PR is merged; tests MUST NOT depend on
  live external systems (iRODS, Oracle, S3, Globus, Trino) unless explicitly marked and excluded
  from the default build.
- Tests that execute generated scripts MUST write them under the module's `target/` directory
  (CI agents mount `/tmp` noexec).
- New or changed REST endpoints MUST be added or updated in the `src/hpc-postman` "HPC Server API"
  collection with a working example request and test scripts that assert the status code and the
  key response fields, used for manual verification on DEV/UAT. Requests
  MUST use environment/collection variables; committed environments and globals MUST NOT contain
  real credentials, tokens, or secrets.
- Changes to `hpc-web` (including the Next.js build run by `frontend-maven-plugin`) and `hpc-cli`
  MUST build cleanly with `mvn clean install` in their project directory.

Rationale: the CI build is the shared gate for DEV, UAT, and PROD deployments.

### VI. Integration Isolation & Resilient Background Work

- Within `hpc-server`, all code that communicates with external systems (iRODS, S3-compatible
  archives, Globus, Aspera, Google Drive/Cloud Storage, Box, LDAP/OIDC/SPS, cloud services such as
  AWS Secrets Manager) and all of their vendor SDK dependencies MUST live in
  `hpc-integration-impl`.
- The integration layer is exposed only through `Hpc*Proxy` interfaces in `hpc-integration-api`
  whose signatures use HPC domain types. Vendor SDK types MUST NOT appear in those interfaces, and
  modules above the integration layer MUST NOT declare vendor SDK dependencies or import SDK types.
- New archive types implement `HpcDataTransferProxy` (`HpcDataTransferProxyImpl` in their own
  package) and are registered by `HpcDataTransferType` in Spring XML. Callers select a proxy by
  type and MUST NOT special-case a vendor.
- Existing code that violates this isolation MUST be moved behind an integration interface when it
  is next modified.
- New S3 work MUST use AWS SDK v2; SDK v1 code is legacy and slated for removal.
- Long-running transfers and bulk operations MUST run asynchronously as persisted tasks processed
  by the scheduler, not within the REST request thread.
- Task processing MUST be restart-safe: in-process state MUST be recoverable on server restart
  without duplicating or losing work.

Rationale: confining integrations behind HPC interfaces lets us add or switch integrated solutions
by changing only the integration layer and configuration. Transfers can take hours to days and
span multiple external systems that fail independently.

### VII. REST API Clients (hpc-web, hpc-cli, utils scripts)

- `hpc-web`, `hpc-cli`, and the `utils/scripts` `dm_*` commands are clients of the public REST API.
  All data-management operations MUST go through that API using `hpc-client`, `hpc-dto`, and
  `hpc-domain-types`. Clients MUST NOT depend on `hpc-domain-model` or other server modules, and
  MUST NOT access the Oracle database, iRODS, or HPC-DME archives directly.
- Clients MAY use third-party SDKs only to act against a user's own external accounts (e.g.
  Google OAuth consent in `hpc-web`, Globus endpoint browsing in `hpc-cli`); the resulting tokens
  or locations are passed to the REST API.
- A spec that adds or changes an API capability MUST state whether `hpc-web`, `hpc-cli`, and the
  `dm_*` scripts need matching changes, and either deliver them in the same release or explicitly
  defer them.
- New `hpc-web` UI MUST be built in the Next.js app (`hpc-web/hpc-web-frontend`). Thymeleaf
  templates are maintenance-only: fixes are allowed, new pages are not.
- CLI commands and `dm_*` script arguments and output formats are a user contract (users automate
  with them) and follow the same backward-compatibility rules as the REST API (Principle II).

Rationale: one API serves every client, so behavior and authorization are enforced in one place,
and users' scripted workflows keep working across releases.

### VIII. Safe Rollout, Rollback & Runtime Changes

- A feature that changes configuration, credentials, the schema, or a resource shared with other
  components or environments MUST define in its spec (Operational Impact) and plan (Rollout,
  Rollback & Coexistence) before implementation:
  - coexistence: which releases run side by side (DEV1/DEV2, API and the two scheduler WARs on a
    host, hosts not yet upgraded) and that each keeps working;
  - shared resources: what is shared between environments or components (secret prefixes,
    database rows, accounts, buckets) and how one environment's change affects the others;
  - rollback: what the previous release needs to run again (old properties, rows, secrets,
    credentials) and how long it is kept (the rollback window);
  - rotation: how credentials or keys are rotated during and after the rollback window, including
    values still held by in-flight work (transfers, presigned URLs, tokens);
  - cleanup: removal of legacy values happens only after every consumer is migrated and the
    rollback window has closed, as a separate, explicit step.
- Each WAR (API, scheduler, scheduler-migration) has its own Spring context. A change applied at
  runtime through the API reaches only the API WAR; the plan MUST state how the other WARs pick it
  up (restart, their own reload) and what happens in between.
- Runtime state changes (reloading configuration or credentials, swapping a pool, client or
  cache) MUST:
  - validate the new state completely, including a real connection where one is used, before
    publishing it (a pool or lazy connection that has not authenticated does not count);
  - publish atomically, as one immutable snapshot that readers see whole or not at all;
  - keep the previous state in use when any step fails, and undo or avoid persistent writes (DB
    rows, files) made before the failure;
  - do nothing when the new state equals the current one;
  - be safe for concurrent readers and serialize concurrent writers;
  - close resources they replace (pools, drivers, SDK clients) and release owned resources on
    shutdown (`DisposableBean` / `destroy-method`);
  - preserve existing behavior for records the change does not target (e.g. unclassified rows
    stay in their default group).

Rationale: HPC-DME environments share hosts, databases and secrets, and are upgraded one at a time;
designs that only describe the end state break the environments still on the old release and leave
no safe way back.

### IX. Reuse & Extensibility (DRY, Open–Closed)

- DRY: each piece of logic, SQL statement, validation rule, DTO ⇄ domain mapping, constant and
  property key MUST have a single source. Before adding code, search for an existing helper, base
  class, utility (e.g. `hpc-common`, `HpcRestServiceImpl`) or query and reuse or extend it.
- The same non-trivial logic MUST NOT be copied into a second place; it is extracted into a shared
  method or class in the lowest layer that every caller may use (Principle I). Parallel types that
  serve distinct roles (DTO vs. domain-model, Oracle vs. Trino DAO implementations) are not
  duplication.
- Open–closed: existing code is open for extension and closed for modification. Behavior that
  varies by a type (transfer/archive type, integrated system, auth provider, search source) MUST be
  added as a new implementation of an existing interface, registered in Spring (an XML map or an
  `EnumMap` keyed by the type), not as a new `if`/`else` or `switch` branch on that type in
  existing callers (see Principle VI).
- A new variation point that is expected to gain more cases MUST be introduced as an interface
  plus registry, not as a conditional.
- Shared, stable classes (`Hpc*Proxy` and service interfaces, base classes, contract types) are
  extended rather than changed in behavior. Bug fixes are exempt. Any other behavior change to such
  a class where an extension point would serve MUST be justified in the plan's Complexity Tracking.

Rationale: duplicated code drifts and gets fixed in one copy only; type conditionals spread across
callers make every new archive, provider or source a risky edit of working code instead of an
isolated, testable addition.

## Technology & Coding Standards

- Java 21 across all Maven projects. Server: Spring 6, Apache CXF 4 (JAX-RS), Jakarta EE, Jargon
  (iRODS). Web: Spring Boot 3 with a Next.js (React) frontend in `hpc-web/hpc-web-frontend`;
  legacy pages use Thymeleaf. CLI: Spring Shell, distributed via `utils/hpc-client` and wrapped by
  `utils/scripts`.
- Prefer libraries and patterns already used in neighboring classes before introducing new ones.
- Classes/interfaces are prefixed `Hpc`; implementations are suffixed `Impl`.
- Every Java file carries the standard HPC copyright/license header; classes carry `@author`
  Javadoc. Every handwritten Java method, including private helpers, MUST have complete Javadoc:
  describe its purpose, document every parameter (including type parameters) with `@param`, the
  return value with `@return` for non-void methods, and every declared exception with `@throws`.
  Documentation MUST remain accurate when a method's signature or behavior changes. Do not add
  `@return` to void methods or invent parameters, return values, or exceptions. `@Override`
  methods implementing an interface are documented on the interface method, not repeated on the
  implementation.
- Java declaration order MUST follow the established banner-comment sections: Constants →
  Instance members → Constructors → Post Construction Initialization → Methods →
  `<Interface> Interface Implementation` → Helper Methods. New members go in the matching section;
  private helper methods MUST appear under Helper Methods, last in the class. Unrelated declarations
  MUST NOT be reordered, and existing classes that deviate are not reorganized unless requested.
- Changes MUST match the indentation and formatting of the file being edited; code that is not
  being changed MUST NOT be reformatted, keeping diffs reviewable.
- Log messages use SLF4J `{}` placeholders rather than string concatenation.
- Logging uses SLF4J. Configuration is injected via `@Value("${...}")` from
  `hpc-server.properties`; Spring wiring uses the per-module `*-beans-configuration.xml`.
- Project versions MUST be changed in all POMs together (via `versions-maven-plugin`), along with
  `hpc-web` `<api.version>`, the CLI banner version, `utils/version`, and `utils/hpc-client` jars.

## Development Workflow & Release Process

- Every feature or fix is tracked by a Jira issue in project `HPCDATAMGM`.
- Branches are named `features/HPCDATAMGM-<id>` and created from the active `releases/X.Y.Z`
  branch. Commit messages use `HPCDATAMGM-<id>: <Jira summary>`.
- Each feature's Spec Kit artifacts (`spec.md`, `plan.md`, `tasks.md`, ...) live in a directory
  named by its Jira key: `specs/HPCDATAMGM-<id>/`.
- Specs are the permanent design record: they are committed with the feature's code, merged with
  it, and never deleted after release. Later changes to the same area get a new spec under their
  own Jira key that references the earlier one; existing specs are only edited to correct errors.
- PRs target the release branch and are squash-merged after review and a green CI build.
  Force-pushes and branch deletions are blocked; history MUST NOT be rewritten.
- Promotion path is DEV → UAT → PROD via Jenkins/GitHub Actions. Specs MUST identify any required
  configuration/property changes, migration scripts, and deployment ordering (API vs. web vs.
  scheduler vs. scheduler-migration).
- Documentation updates required by the feature (see Documentation) are part of the feature, not
  follow-up work.
- Operator checks with logic beyond a short list of commands (loops, parsing, comparisons) MUST be
  version-controlled, tested code (a script with a test harness, a small Java tool, or a startup
  self-check in the application), not shell embedded in Markdown. Commands that remain in Markdown
  MUST stop on the first failure, treat only an explicit "not found" as absent, use only API calls
  the documented permissions allow, be safe to re-run, verify what they created, and keep secrets
  out of argv, history and output.
- Changes stay consistent across artifacts: when behavior changes (during implementation or in
  response to review), the same commit updates every artifact that describes it — spec, plan,
  research, data-model, contracts, quickstart, tasks, Javadoc, Copilot instructions and the PR
  description (including test counts and validation evidence).
- Review findings are fixed by pattern, not by instance: search for the same issue in every file of
  the feature and every branch that contains it (stacked PRs), fix all occurrences, and add a test
  when the finding is testable.

## Documentation (`doc/`)

- Feature design lives in `specs/HPCDATAMGM-<id>/` (`spec.md`, `plan.md`, `data-model.md`,
  `contracts/`), which is the source of truth. The spec and plan MUST cover the concerns of the
  design doc template (`doc/development/DME Design Doc Template.docx`) where applicable: purpose,
  background, scope, assumptions, constraints (spec); hardware/infrastructure changes, software
  architecture, API design, UI design, system integration, and database objects (plan, data
  model, contracts). The plan's Design headings mirror the template's sections and MUST be kept.
- A Word design document MAY be generated from the spec and plan; it is optional and the
  developer is asked after `/speckit-plan` (or runs the `hpc-design-doc` skill on demand). It is
  written to `doc/development/HPCDATAMGM-<id> - <title>.docx` from the template, fully regenerated
  each time with a new Version History row, and MUST NOT be edited by hand — change the spec/plan
  and regenerate.
- Existing design docs in `doc/development/` are reference material. Specs SHOULD cite the ones
  covering the area being changed; they are not updated retroactively — the spec supersedes them
  for what it changes.
- `doc/guides/HPC_API_Specification.docx` MUST be updated for every new or changed endpoint (URL,
  method, path/query parameters, request/response examples) in the same feature.
- User and admin guides (`doc/guides/HPC_User_Guide.docx`, the `doc/guides/*GettingStarted.docx`
  guides, `doc/development/HPC_Admin_Guide.docx`) and deployment/upgrade docs in
  `doc/development/` SHOULD be updated for user-visible or operational changes; the spec states
  which documents are affected.
- `doc/` MUST NOT contain real credentials or private keys.

## Governance

- This constitution supersedes conflicting guidance in plans, specs, and task lists. Per-project
  Copilot instructions (e.g. `src/hpc-server/.github/copilot-instructions.md`) provide day-to-day
  detail and MUST stay consistent with it. GitHub Copilot code review reads only the repository
  root `.github/copilot-instructions.md` and `.github/instructions/*.instructions.md`, so each
  per-project file is mirrored there by `.github/scripts/sync-copilot-instructions.sh`.
- `/speckit-plan` MUST include a Constitution Check; any violation MUST be recorded in the plan's
  Complexity Tracking with a justification and the simpler alternative rejected.
- Amendments are made by PR to this file, reviewed by the HPC-DME development team, and versioned
  semantically: MAJOR for removed/redefined principles, MINOR for new principles or materially
  expanded guidance, PATCH for clarifications.
- Reviewers verify constitution compliance as part of PR review.

**Version**: 1.4.0 | **Ratified**: 2026-11-29 | **Last Amended**: 2026-12-21
