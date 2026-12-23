---

description: "Task list template for HPC-DME feature implementation"
---

# Tasks: [FEATURE NAME]

**Jira**: [HPCDATAMGM-###](https://tracker.nci.nih.gov/browse/HPCDATAMGM-###)

**Input**: Design documents from `specs/HPCDATAMGM-###/`

**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, contracts/

**Tests**: Constitution Principle V overrides the generic "tests are optional" rule. Unit tests
(JUnit 5 + Mockito) are REQUIRED for new or changed business/application service logic, and a
regression test is REQUIRED for unit-testable bug fixes. Postman requests are REQUIRED for new or
changed endpoints. Other test types are included only if requested.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- Server modules: `src/hpc-server/<module>/src/main/java/gov/nih/nci/hpc/...`; tests in `src/hpc-server/<module>/src/test/java/...`
- XSD sources: `src/hpc-server/{hpc-dto,hpc-domain-types,hpc-domain-model}/src/main/resources/schema/`
- Oracle migration: `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/`
- Web UI: `src/hpc-web/hpc-web-frontend/` (Next.js); controllers in `src/hpc-web/src/main/java/gov/nih/nci/hpc/web/`
- CLI: `src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/`; scripts in `utils/scripts/`
- Postman: `src/hpc-postman/postman/collections/HPC Server API/`
- Adjust to the structure in plan.md

<!--
  ============================================================================
  IMPORTANT: The tasks below are SAMPLE TASKS for illustration purposes only.

  The /speckit-tasks command MUST replace these with actual tasks based on:
  - User stories from spec.md (with their priorities P1, P2, P3...)
  - Feature requirements and design sections from plan.md
  - Entities from data-model.md
  - Endpoints from contracts/
  - Client Impact, Operational Impact and Documentation Impact from spec.md

  Within each story, order server work by layer: XSD/DTO → REST API interface → REST impl →
  bus service → app service → DAO/integration → Spring wiring → unit tests.

  DO NOT keep these sample tasks in the generated tasks.md file. Omit tasks that do not apply.
  ============================================================================
-->

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Branch and shared scaffolding

- [ ] T001 Confirm branch `features/HPCDATAMGM-###` is based on the target `releases/X.Y.Z` branch
- [ ] T002 [P] Create migration directory `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/` if it does not exist

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Contract, schema and configuration changes that MUST be complete before ANY user story can be implemented

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

Examples of foundational tasks (adjust based on the plan):

- [ ] T003 [P] Add/extend shared types in `src/hpc-server/hpc-domain-types/src/main/resources/schema/[file].xsd`
- [ ] T004 [P] Add/extend domain model types in `src/hpc-server/hpc-domain-model/src/main/resources/schema/[file].xsd`
- [ ] T005 [P] Add/extend request/response DTOs in `src/hpc-server/hpc-dto/src/main/resources/schema/[file].xsd`
- [ ] T006 Write Oracle migration script `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/[script].sql` and update base DDL in `src/hpc-server/hpc-dao-impl/src/main/scripts/schema/[file].sql`
- [ ] T007 [P] Add properties with defaults to `src/hpc-server/hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties`; keys read by shared code (app/bus/DAO/integration) also go in `src/hpc-server/hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties` and `src/hpc-server/hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`
- [ ] T008 [P] Add/extend integration proxy interface in `src/hpc-server/hpc-integration-api/src/main/java/gov/nih/nci/hpc/integration/[Proxy].java` and add the new methods to every implementation in `src/hpc-server/hpc-integration-impl` so the server still compiles (story-specific behavior comes in the story phase)

**Checkpoint**: Foundation ready - `mvn -DskipTests install` in `src/hpc-server` succeeds (every interface changed in this phase is implemented); user story implementation can now begin

---

## Phase 3: User Story 1 - [Title] (Priority: P1) 🎯 MVP

**Goal**: [Brief description of what this story delivers]

**Independent Test**: [How to verify this story works on its own]

### Implementation for User Story 1

- [ ] T009 [US1] Add method to `src/hpc-server/hpc-ws-rs-api/src/main/java/gov/nih/nci/hpc/ws/rs/[Hpc*RestService].java`
- [ ] T010 [US1] Implement endpoint in `src/hpc-server/hpc-ws-rs-impl/src/main/java/gov/nih/nci/hpc/ws/rs/impl/[Hpc*RestServiceImpl].java`
- [ ] T011 [US1] Add bus service method (DTO ⇄ domain) in `src/hpc-server/hpc-bus-service-impl/src/main/java/gov/nih/nci/hpc/bus/impl/[Hpc*BusServiceImpl].java`
- [ ] T012 [US1] Add app service logic with input validation in `src/hpc-server/hpc-app-service-impl/src/main/java/gov/nih/nci/hpc/service/impl/[Hpc*ServiceImpl].java`
- [ ] T013 [P] [US1] Add DAO SQL (bind parameters) in `src/hpc-server/hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/[Hpc*DAOImpl].java`
- [ ] T014 [P] [US1] Implement the story's proxy behavior in `src/hpc-server/hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/[system]/impl/[Class].java`
- [ ] T015 [US1] Wire new beans in `src/hpc-server/[module]/src/main/resources/META-INF/spring/[module]-beans-configuration.xml`

### Tests for User Story 1 (REQUIRED for service logic - Constitution V)

- [ ] T016 [P] [US1] Unit tests for app service logic in `src/hpc-server/hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/[Hpc*ServiceImplTest].java`
- [ ] T017 [P] [US1] Unit tests for bus service logic in `src/hpc-server/hpc-bus-service-impl/src/test/java/gov/nih/nci/hpc/bus/impl/[Hpc*BusServiceImplTest].java`
- [ ] T018 [P] [US1] Add/update Postman request with test scripts asserting status and key response fields in `src/hpc-postman/postman/collections/HPC Server API/[Folder]/[Request].request.yaml`
- [ ] T018a [P] [US1] Failure-path tests for each guarantee in plan.md Failure Handling & Recovery / Security (fail closed, previous state kept, retry after failure, no-op when unchanged, whole exception chain free of secrets) in `src/hpc-server/[module]/src/test/java/...`

### Clients for User Story 1 (per spec Client Impact)

- [ ] T019 [P] [US1] Add Next.js page/component in `src/hpc-web/hpc-web-frontend/[path]` and `/api/**` controller in `src/hpc-web/src/main/java/gov/nih/nci/hpc/web/controller/[Controller].java`
- [ ] T020 [P] [US1] Add/update CLI command in `src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/[Command].java`
- [ ] T021 [P] [US1] Add/update `dm_*` script in `utils/scripts/[script]`

**Checkpoint**: At this point, User Story 1 should be fully functional and testable independently

---

## Phase 4: User Story 2 - [Title] (Priority: P2)

**Goal**: [Brief description of what this story delivers]

**Independent Test**: [How to verify this story works on its own]

### Implementation for User Story 2

- [ ] T022 [US2] [Layered implementation tasks as in User Story 1]

### Tests for User Story 2 (REQUIRED for service logic - Constitution V)

- [ ] T023 [P] [US2] [Unit tests and Postman requests]

**Checkpoint**: At this point, User Stories 1 AND 2 should both work independently

---

[Add more user story phases as needed, following the same pattern]

---

## Phase N: Polish, Documentation & Release Readiness

**Purpose**: Cross-cutting work required before the PR is merged

- [ ] TXXX Run `mvn clean install` in `src/hpc-server` (and in `src/hpc-web` / `src/hpc-cli` if changed)
- [ ] TXXX Run every command written in quickstart.md, tasks.md and plan.md once, as written, on a clean checkout (single server modules: `mvn -pl <module> -am package -Dtest=<Test> -Dsurefire.failIfNoSpecifiedTests=false`); fix the text where it fails
- [ ] TXXX [P] Update `doc/guides/HPC_API_Specification.docx` for new/changed endpoints
- [ ] TXXX [P] Update user/admin guides listed in the spec's Documentation Impact
- [ ] TXXX Verify on DEV with the Postman requests and the spec's acceptance scenarios
- [ ] TXXX Run quickstart.md validation
- [ ] TXXX Confirm configuration, migration, deployment order, coexistence, rollback and cleanup gates from plan.md are recorded for DEV/UAT/PROD
- [ ] TXXX Sync artifacts with the code: spec, plan, research, data-model, contracts, quickstart, Javadoc and Copilot instructions describe the behavior as implemented (`/speckit-reconcile-run` if the design changed)
- [ ] TXXX Run `/hpc-pre-review` and fix its findings before opening the PR; put the final test counts and validation evidence in the PR description

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies - can start immediately
- **Foundational (Phase 2)**: Depends on Setup completion - BLOCKS all user stories
- **User Stories (Phase 3+)**: All depend on Foundational phase completion
  - User stories can then proceed in parallel (if staffed)
  - Or sequentially in priority order (P1 → P2 → P3)
- **Polish (Final Phase)**: Depends on all desired user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Foundational (Phase 2) - No dependencies on other stories
- **User Story 2 (P2)**: Can start after Foundational (Phase 2) - May integrate with US1 but should be independently testable
- **User Story 3 (P3)**: Can start after Foundational (Phase 2) - May integrate with US1/US2 but should be independently testable

### Within Each User Story

- XSD/DTO changes before code that uses the generated types
- Server layers top-down for interfaces, then implementations: REST → bus → app service → DAO/integration
- Unit tests alongside the service logic they cover
- Server endpoint before the web/CLI/script clients that call it
- Story complete before moving to next priority

### Parallel Opportunities

- XSD changes in different model modules marked [P] can run in parallel
- DAO and integration implementations in a story marked [P] can run in parallel
- Unit tests, Postman requests and client changes marked [P] can run in parallel once the endpoint exists
- Different user stories can be worked on in parallel by different team members

---

## Parallel Example: User Story 1

```text
# After the REST/bus/app service methods exist:
Task: "Unit tests for app service logic in src/hpc-server/hpc-app-service-impl/src/test/java/.../[Hpc*ServiceImplTest].java"
Task: "Add/update Postman request in src/hpc-postman/postman/collections/HPC Server API/[Folder]/[Request].request.yaml"
Task: "Add/update CLI command in src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/[Command].java"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational (CRITICAL - blocks all stories)
3. Complete Phase 3: User Story 1
4. **STOP and VALIDATE**: Test User Story 1 independently (unit tests, `mvn clean install`, Postman on DEV)
5. Deploy to DEV/demo if ready

### Incremental Delivery

1. Complete Setup + Foundational → Foundation ready
2. Add User Story 1 → Test independently → DEV deploy (MVP!)
3. Add User Story 2 → Test independently → DEV deploy
4. Each story adds value without breaking previous stories
5. Complete Polish phase → PR to `releases/X.Y.Z` → UAT

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Each user story should be independently completable and testable
- Commit messages use `HPCDATAMGM-###: <Jira summary>`
- Stop at any checkpoint to validate story independently
- Avoid: vague tasks, same file conflicts, cross-story dependencies that break independence
