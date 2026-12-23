# Feature Specification: [FEATURE NAME]

**Jira**: [HPCDATAMGM-###](https://tracker.nci.nih.gov/browse/HPCDATAMGM-###)

**Feature Branch**: `features/HPCDATAMGM-###`

**Target Release**: `releases/[X.Y.Z]`

**Created**: [DATE]

**Status**: Draft

**Input**: User description: "$ARGUMENTS"

<!--
  JIRA INPUT: The usual input is a Jira user story written in the team format (/hpc-user-story):
  "As a…", Background, Scope, Acceptance Criteria, Tech Notes, Operational Impact, Open Questions,
  Dependencies. Map it section by section as described in the comments below. Every Jira
  Acceptance Criterion MUST be covered by at least one acceptance scenario or FR, tagged
  "(Jira AC n)". Do not drop Jira content; if it fits no section, put it in Assumptions.

  EMPTY SECTIONS: Never remove a heading or table row. A section or row that does not apply says
  `N/A`; one that applies but has nothing yet says `None.`
-->

**Related**: [Blocks / blocked-by / related Jira keys (from the story's Dependencies), earlier specs
(`specs/HPCDATAMGM-###/`) or design docs in `doc/development/` covering this area, or `None.`]

## Background *(mandatory)*

<!--
  From the Jira Background: the current state relevant to this feature (or, for a new feature, the
  functional areas it extends or unlocks), and the problem being solved. Keep the exact property,
  table, column, enum and class names from the story. No decisions here; they go in Tech Notes,
  Scope or requirements.
-->

[Current behavior and the problem or need this feature addresses]

## Scope *(mandatory)*

<!-- From the Jira Scope In/Out lists; keep the Jira keys of stories that cover Out items. -->

### In Scope

- [Capability delivered by this feature]

### Out of Scope

- [Related problem or capability this feature explicitly does not address]

## User Scenarios & Testing *(mandatory)*

<!--
  From the Jira "As a…" statement and Acceptance Criteria: the "As a…" actor and goal become
  User Story 1 (P1). Group the Jira ACs into independently testable stories by priority and turn
  each into a Given/When/Then acceptance scenario tagged "(Jira AC n)". Failure-case ACs
  (missing, malformed, unreachable, disabled) also go in Edge Cases.
-->

<!--
  IMPORTANT: User stories should be PRIORITIZED as user journeys ordered by importance.
  Each user story/journey must be INDEPENDENTLY TESTABLE - meaning if you implement just ONE of them,
  you should still have a viable MVP (Minimum Viable Product) that delivers value.

  Assign priorities (P1, P2, P3, etc.) to each story, where P1 is the most critical.
  HPC-DME actors include: data owners/curators, group admins, system admins, API/script users
  (dm_* scripts, CLI, external pipelines), web UI users, and the scheduler (background tasks).
  Name the actor and the client (REST API, web UI, CLI, dm_* scripts) in each story.
-->

### User Story 1 - [Brief Title] (Priority: P1)

[Describe this user journey in plain language, naming the actor and the client used]

**Why this priority**: [Explain the value and why it has this priority level]

**Independent Test**: [Describe how this can be tested independently - e.g., "Can be fully tested by [specific action] and delivers [specific value]"]

**Acceptance Scenarios**:

1. **Given** [initial state], **When** [action], **Then** [expected outcome]
2. **Given** [initial state], **When** [action], **Then** [expected outcome]

---

### User Story 2 - [Brief Title] (Priority: P2)

[Describe this user journey in plain language]

**Why this priority**: [Explain the value and why it has this priority level]

**Independent Test**: [Describe how this can be tested independently]

**Acceptance Scenarios**:

1. **Given** [initial state], **When** [action], **Then** [expected outcome]

---

### User Story 3 - [Brief Title] (Priority: P3)

[Describe this user journey in plain language]

**Why this priority**: [Explain the value and why it has this priority level]

**Independent Test**: [Describe how this can be tested independently]

**Acceptance Scenarios**:

1. **Given** [initial state], **When** [action], **Then** [expected outcome]

---

[Add more user stories as needed, each with an assigned priority]

### Edge Cases

<!--
  ACTION REQUIRED: Replace with the edge cases for this feature. Include the Jira failure-case
  ACs, tagged "(Jira AC n)". Consider HPC-DME specifics:
  very large files/collections, long-running transfers, archive types (S3-compatible, Glacier/
  deep archive, POSIX), partial failure across iRODS/Oracle/archive, server restart mid-task,
  permission denied, concurrent requests on the same path.
  For configuration, credential or schema changes also cover: unset, blank, padded or placeholder
  values; values that are present but unusable (wrong format or length, rejected by the target
  system); the previous release running side by side; rollback; resources shared with other
  environments; how each WAR (API, scheduler, scheduler-migration) picks the change up; and use
  of the system while the change is applied.
-->

- What happens when [boundary condition]?
- How does system handle [error scenario]?

## Requirements *(mandatory)*

<!--
  ACTION REQUIRED: The content in this section represents placeholders.
  Fill them out with the right functional requirements. Each Jira AC MUST map to at least one FR
  or acceptance scenario, tagged "(Jira AC n)".

  Jira Open Questions become [NEEDS CLARIFICATION: …] markers on the affected FR (keep the
  story's candidate answer in the marker) so /speckit-clarify resolves them. They count toward the
  limit of 3 markers; if there are more, mark the 3 with the most impact and list the rest under
  Assumptions as "Open (from Jira): …".
-->

### Functional Requirements

- **FR-001**: System MUST [specific capability]
- **FR-002**: System MUST [specific capability]
- **FR-003**: Users MUST be able to [key interaction]

*Example of marking unclear requirements:*

- **FR-004**: System MUST [behavior] for [NEEDS CLARIFICATION: which archive types / clients?]

### Authorization *(mandatory)*

<!--
  Constitution Principle IV: state who may perform each action (e.g. data owner, group admin,
  system admin, any user with READ/WRITE/OWN permission on the collection or data object).
-->

- [Action]: [Who is allowed, and what happens for users who are not]

### Key Entities *(include if feature involves data)*

- **[Entity 1]**: [What it represents, key attributes without implementation]
- **[Entity 2]**: [What it represents, relationships to other entities]

### API Compatibility *(include if the REST API, CLI, or dm_* scripts change)*

<!--
  Constitution Principles II and VII: changes to existing endpoints, DTOs, CLI commands and dm_*
  script arguments/output MUST be backward compatible. A breaking change requires a new endpoint
  version and a deprecation note here.
-->

- [New/changed capability and whether it is additive; any deprecation and its timeline]

### Client Impact *(mandatory)*

<!--
  Constitution Principle VII: for each client state "change required", "no change", or
  "deferred (reason / follow-up Jira)". New web UI goes in the Next.js app, not Thymeleaf.
-->

| Client | Impact |
|--------|--------|
| Web UI (`hpc-web`) | [change required / no change / deferred] |
| CLI (`hpc-cli`) | [change required / no change / deferred] |
| `dm_*` scripts (`utils/scripts`) | [change required / no change / deferred] |

## Success Criteria *(mandatory)*

<!--
  ACTION REQUIRED: Define measurable success criteria.
  These must be technology-agnostic and measurable.
-->

### Measurable Outcomes

- **SC-001**: [Measurable metric]
- **SC-002**: [Measurable metric]

## Operational Impact *(mandatory)*

<!--
  Development Workflow: identify what is needed to deploy and run this feature. Describe it at the
  level of "what" here; the plan gives exact properties, scripts and ordering. Sort each numbered
  step of the Jira Operational Impact into the matching item below, keeping its "Optional:" label
  and its dependencies. Write `N/A` for items that do not apply.
-->

- **Configuration**: [New or changed settings, per-environment values, archive/DOC configuration]
- **Data migration**: [Changes to existing records or schema, backfill of existing data]
- **Infrastructure**: [New servers, VMs, storage, network access, external accounts or credentials]
- **Deployment**: [Components affected (API, scheduler, scheduler-migration, web, CLI) and any required ordering]
- **Coexistence & rollback** (Constitution VIII): [Which releases and environments run side by side and stay working; resources shared between environments (secret prefixes, DB rows, accounts); what the previous release needs to run again and how long it is kept]
- **Credential rotation**: [How credentials or keys are rotated during and after the rollback window, including values held by in-flight work]
- **Cleanup**: [Legacy values to remove, gated on every consumer migrated and the rollback window closed]

## Documentation Impact *(mandatory)*

<!--
  Constitution "Documentation (doc/)": the API specification MUST be updated for new or changed
  endpoints; guides SHOULD be updated for user-visible or operational changes. Answer `no` (or
  `N/A`) for rows that do not apply; never remove a row.
-->

| Document | Update needed |
|----------|---------------|
| `doc/guides/HPC_API_Specification.docx` | [yes - endpoints / no] |
| `doc/guides/HPC_User_Guide.docx` / `*GettingStarted.docx` | [yes - section / no] |
| `doc/development/HPC_Admin_Guide.docx` / deployment docs | [yes - section / no] |

## Assumptions

<!--
  ACTION REQUIRED: Record reasonable defaults chosen when the feature description did not
  specify certain details, and the entry criteria for the feature to work (e.g. required
  configuration, existing archives, user permissions). Write `None.` if there are none.
-->

- [Assumption about users, scope, data or environment]

## Tech Notes

<!--
  Copy the Jira Tech Notes word for word, one numbered item each (TN-001, TN-002, …, in Jira
  order). Tech Notes include constraints (e.g. no fallback, must work with existing
  Cloudian/VAST/AWS archives, no downtime) and any other technical guidance and direction from the
  architect or developers (e.g. the approach to take, components or patterns to use or reuse,
  naming rules). This section replaces the stock template's Constraints.
  /speckit-plan MUST follow every Tech Note and list each one in its Tech Notes Compliance table;
  a plan that deviates must record it in its Complexity Tracking. Add any further rules on how the
  feature works or is built as further TN items. Write `None.` if there are none.
-->

- **TN-001**: [Tech Note]
