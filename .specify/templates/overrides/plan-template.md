# Implementation Plan: [FEATURE]

**Jira**: [HPCDATAMGM-###](https://tracker.nci.nih.gov/browse/HPCDATAMGM-###) | **Branch**: `features/HPCDATAMGM-###` | **Date**: [DATE] | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/HPCDATAMGM-###/spec.md`

**Note**: This template is filled in by the `/speckit-plan` command; its definition describes the execution workflow.

## Summary

[Extract from feature spec: primary requirement + technical approach from research]

## Technical Context

<!--
  Pre-filled with the HPC-DME stack. Keep the lines that apply, delete the ones that don't, and
  replace bracketed items. Mark unknowns as NEEDS CLARIFICATION.
-->

**Language/Version**: Java 21 (all Maven projects); JavaScript (not TypeScript) with React 19 + Next.js 15 for new web UI

**Primary Dependencies**: Spring 6, Apache CXF 4 (JAX-RS), Jakarta EE, JAXB (XSD-generated model), Jargon (iRODS), AWS SDK v2 (S3); web: Spring Boot 3; CLI: Spring Shell. [Add feature-specific libraries]

**Storage**: Oracle (read/write, `JdbcTemplate`); Trino (read-only, if used); iRODS (metadata/namespace); archives: [S3-compatible / Glacier / POSIX / N/A]

**External Integrations**: [Globus / Aspera / Google Drive / Google Cloud Storage / Box / LDAP / OIDC / SPS / AWS Secrets Manager / none]

**Testing**: JUnit 5 + Mockito unit tests in `*-impl` modules; `mvn clean install` in `src/hpc-server` (and `src/hpc-web` / `src/hpc-cli` when changed); Postman "HPC Server API" collection for DEV/UAT verification

**Target Platform**: Linux servers (API WAR + scheduler WAR + scheduler-migration WAR), deployed DEV → UAT → PROD via Jenkins

**Project Type**: REST web service with web UI and CLI clients

**Affected Projects**: [hpc-server / hpc-web / hpc-cli / utils/scripts]

**Performance Goals**: [e.g. throughput for bulk registration, transfer rate, query latency or N/A]

**Constraints**: [The spec's Tech Notes, which this plan MUST follow, plus e.g. backward-compatible API, restart-safe tasks, no downtime, large files (TB-scale)]

**Scale/Scope**: [e.g. number of files/collections, data volume, concurrent users]

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

<!--
  Mark each gate [x] PASS, N/A (with reason), or VIOLATION (record in Complexity Tracking).
-->

- [ ] **I. Layered architecture**: changes follow REST → bus → app service → DAO/integration; no upward calls or skipped layers; scheduler calls bus services only
- [ ] **II. Contract-first API**: model changes made in `.xsd`/`.xjb`; DTOs only in REST/bus layers; domain-model only in core code; changes are backward compatible (or versioned with deprecation)
- [ ] **III. Data integrity**: Oracle changes have a `migration/release-X.Y.Z/` script and updated base DDL; bind parameters only; Trino read-only; partial-failure behavior across iRODS/Oracle/archive defined
- [ ] **IV. Security**: no committed secrets; nothing sensitive logged, returned, chained as an exception cause or echoed from untrusted input; secrets read only where used and validated at startup through the consuming code path; config values checked for blanks/placeholders/format; endpoints enforce authentication and authorization as stated in the spec; inputs validated; new dependencies justified and CVE-free
- [ ] **V. Testing**: unit tests planned for new/changed service logic and for every failure guarantee in Failure Handling (incl. retry and no-op paths, whole exception chain for redaction); regression test for bug fixes; Postman requests with assertions for new/changed endpoints; every documented command run as written; builds pass
- [ ] **VI. Integration isolation**: external calls and vendor SDKs only in `hpc-integration-impl` behind `Hpc*Proxy` interfaces using HPC types; new archive types via `HpcDataTransferProxy`; S3 uses SDK v2; long-running work runs as restart-safe scheduled tasks
- [ ] **VII. Clients**: web/CLI/`dm_*` use only the REST API; client impact from the spec is delivered or deferred; new UI in Next.js; CLI/script contracts unchanged or compatible
- [ ] **VIII. Rollout & runtime changes**: coexistence, shared resources, rollback window, rotation and gated cleanup defined (or N/A); runtime reloads validate before publishing, publish atomically, keep the previous state on failure, no-op when unchanged, and close replaced resources; each WAR's pick-up of the change stated
- [ ] **IX. Reuse & extensibility**: existing helpers, base classes and queries reused, no copied logic (DRY); type-specific behavior added as a new implementation registered in Spring (map/`EnumMap`), not new `if`/`switch` branches on the type in existing callers; behavior changes to shared, stable classes (other than bug fixes) justified in Complexity Tracking
- [ ] **Documentation**: API specification and guide updates identified per the spec

## Tech Notes Compliance

*GATE: Re-check after Phase 1 design. One row per Tech Note (TN-xxx) in the spec's `## Tech Notes`;
write `None.` instead of the table if the spec has none.*

<!--
  Tech Notes are constraints plus other architect/developer technical guidance and direction; all
  of them are binding. For each Tech Note, cite the plan section(s) whose design follows it and
  say briefly how.
  Status: PASS, or DEVIATION (record it in Complexity Tracking with the reason). /hpc-jira-spec-trace
  checks this table after /speckit-plan.
-->

| TN | Tech Note (short) | How the plan follows it (section) | Status |
|----|-------------------|-----------------------------------|--------|
| TN-001 | [short form] | [Detailed Design § … : how] | [PASS / DEVIATION] |

## Project Structure

### Documentation (this feature)

```text
specs/HPCDATAMGM-###/
├── spec.md              # /speckit-specify output
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command): REST endpoints, XSD/DTO changes
├── checklists/          # /speckit-specify and /speckit-checklist output
└── tasks.md             # Phase 2 output (/speckit-tasks command - NOT created by /speckit-plan)
```

### Source Code (repository root)

<!--
  ACTION REQUIRED: Keep only the modules/paths this feature touches and list the concrete
  packages/files under them. Delete the rest.
-->

```text
src/hpc-server/
├── hpc-dto/src/main/resources/schema/              # REST DTO XSDs (API contract)
├── hpc-domain-types/src/main/resources/schema/     # shared types XSDs
├── hpc-domain-model/src/main/resources/schema/     # internal domain model XSDs
├── hpc-ws-rs-api/        gov.nih.nci.hpc.ws.rs                  # Hpc*RestService interfaces
├── hpc-ws-rs-impl/       gov.nih.nci.hpc.ws.rs.impl             # Hpc*RestServiceImpl; WEB-INF/spring/hpc-server.properties
├── hpc-bus-service-api/  gov.nih.nci.hpc.bus
├── hpc-bus-service-impl/ gov.nih.nci.hpc.bus.impl               # DTO ⇄ domain orchestration
├── hpc-app-service-api/  gov.nih.nci.hpc.service
├── hpc-app-service-impl/ gov.nih.nci.hpc.service.impl           # domain logic
├── hpc-dao-api/          gov.nih.nci.hpc.dao
├── hpc-dao-impl/         gov.nih.nci.hpc.dao.{oracle,trino}.impl
│   └── src/main/scripts/{schema,migration/release-X.Y.Z}/
├── hpc-integration-api/  gov.nih.nci.hpc.integration            # Hpc*Proxy interfaces
├── hpc-integration-impl/ gov.nih.nci.hpc.integration.<system>.impl
├── hpc-scheduler/        # @Scheduled jobs calling bus services; hpc-scheduler.properties
├── hpc-scheduler-migration/ # @Scheduled data migration / auto-tiering jobs; hpc-scheduler-migration.properties
└── hpc-common/           # HpcException, utilities

src/hpc-web/
├── hpc-web-frontend/     # Next.js app (new UI)
└── src/main/java/gov/nih/nci/hpc/web/   # Spring Boot controllers (/api/** for Next.js)

src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/   # Spring Shell commands
utils/scripts/                                    # dm_* scripts
src/hpc-postman/postman/collections/HPC Server API/
```

**Structure Decision**: [Summarize which projects/modules change and why]

## Design

<!--
  These sections are the design. They map 1:1 to the sections of the design document template
  (doc/development/DME Design Doc Template.docx); the optional hpc-design-doc skill generates
  doc/development/HPCDATAMGM-<id> - <title>.docx from spec.md and this plan, so keep these headings
  (the constitution requires it). Fill in the ones that apply; for any that don't, keep the heading
  and write "N/A – <reason>". Put detailed entity definitions in
  data-model.md and endpoint/XSD details in contracts/, and reference them here.
-->

### Architecture

#### Hardware Architecture

[New VMs/servers, memory/CPU, storage, network/firewall, external accounts — or "N/A – <reason>"]

#### Software Architecture

[High-level changes to components, services and data flows; diagram if helpful]

### Detailed Design

[Core algorithms and logic changes]

| Project/Module | Class / File | Change | Purpose |
|----------------|--------------|--------|---------|
| hpc-server/[module] | [Class] | [new/modified] | [why] |
| hpc-web | [Component/Controller] | [new/modified] | [why] |
| hpc-cli | [Command] | [new/modified] | [why] |

### API Design

<!-- Details in contracts/. One row per new or changed endpoint. -->

| Method | URL | Path/Query Parameters | Request DTO | Response DTO | Compatibility |
|--------|-----|-----------------------|-------------|--------------|---------------|
| [GET] | [/collection/{path}] | [params] | [type] | [type] | [new / additive / v2] |

### User Interface Design

[New or changed screens, navigation, links, menu items, fields and messages; Next.js routes and any `/api/**` controllers. "N/A – <reason>" if no UI change.]

### System Integration

[External systems involved, `Hpc*Proxy` interfaces added/changed, `HpcDataTransferType` registration, scheduler tasks and their lifecycle. "N/A – <reason>" if none.]

### Database Design

<!-- Details in data-model.md. If no database change, write "N/A – <reason>" under each subheading. -->

#### Database Objects

[New/changed tables, views, MVs, columns (with data types), sequences, indexes]

#### Stored Programs

[Procedures/functions added or changed]

#### Migration Scripts

- **Migration script**: `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/[script].sql`
- **Base DDL updated**: `src/hpc-server/hpc-dao-impl/src/main/scripts/schema/[file].sql`

### Failure Handling & Recovery

[Behavior on partial failure across iRODS/Oracle/archive (rollback, retry or reconciliation); restart safety of background tasks. "N/A – <reason>" if not applicable.]

<!--
  For runtime state changes (reload of configuration or credentials, pool/client/cache swap) give
  one row per operation (Constitution VIII). Each guarantee needs a unit test (Constitution V).
-->

| Operation | Validated before publish (how) | On failure | Unchanged input | Concurrency | Resources closed |
|-----------|-------------------------------|------------|-----------------|-------------|------------------|
| [e.g. credential reload] | [e.g. `SELECT 1` on a separate connection] | [previous state kept; DB write rolled back] | [no-op] | [immutable snapshot; writers synchronized] | [old pool/driver closed; `DisposableBean`] |

### Security

[Authentication/authorization enforcement per the spec's Authorization section; input validation; secrets handling; new dependencies and CVE status]

[Redaction: each path where secret material could leave the process (log, exception message or cause, REST error, operator command or output) and how it is prevented and tested. Validation of secret and configuration values at startup.]

### Configuration & Deployment

- **Properties**: [New/changed keys in `hpc-server.properties` (keys read by shared app/bus/DAO/integration code also in `hpc-scheduler.properties` and `hpc-scheduler-migration.properties`) / hpc-web `src/main/resources/appconfigs/*.conf`, with defaults and per-environment values. Note precedence: bundled file < external `${catalina.base}/conf/hpc-server/hpc-server.properties` (wins even when the value is empty) < JVM `-D` options (incl. `JAVA_TOOL_OPTIONS`) and environment variables of the same name (or upper case with `_`); a renamed key can be masked by its bundled default]
- **Spring wiring**: [Beans added to `*-beans-configuration.xml`]
- **Deployment order**: [e.g. run migration → deploy API + scheduler → deploy web]

### Rollout, Rollback & Coexistence

<!--
  Constitution VIII. Write "N/A – <reason>" if the feature changes no configuration, credentials,
  schema or shared resource. Pre-deployment checks with logic beyond a few commands are delivered as
  tested code (script with a test harness, tool or startup self-check), not as shell in quickstart.md.
-->

- **Coexistence**: [Releases/environments/WARs running side by side and why each keeps working]
- **Shared resources**: [What is shared between environments or components and the effect of one environment's change on the others]
- **Rollback**: [What the previous release needs; how long it is kept; steps to roll back]
- **Rotation**: [How credentials/keys are rotated during and after the rollback window; in-flight work holding old values]
- **Runtime pick-up per WAR**: [API / scheduler / scheduler-migration: restart or reload, and behavior in between]
- **Cleanup**: [Legacy values removed, gated on all consumers migrated and the rollback window closed]
- **Pre-deployment checks**: [What is verified before go-live and where the check lives]

## Complexity Tracking

> **Fill ONLY if Constitution Check has violations or Tech Notes Compliance has deviations that must be justified**

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| [e.g., vendor SDK type in bus layer] | [current need] | [why an integration proxy is insufficient] |
| [e.g., TN-002 deviation: …] | [current need] | [why following the Tech Note is insufficient] |
