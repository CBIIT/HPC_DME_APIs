# Feature Specification: [FEATURE NAME]

**Jira**: [HPCDATAMGM-###](https://tracker.nci.nih.gov/browse/HPCDATAMGM-###)

**Feature Branch**: `features/HPCDATAMGM-###`

**Target Release**: `releases/[X.Y.Z]`

**Created**: [DATE]

**Status**: Draft

**Input**: User description: "$ARGUMENTS"

**Related**: [Earlier specs (`specs/HPCDATAMGM-###/`) or existing design docs in `doc/development/`
covering this area — remove if none]

## Background *(mandatory)*

<!--
  Context and motivation: the current behavior/capability in HPC-DME related to this feature and
  the problem being solved or capability being added. Keep it short and user-focused.
-->

[Current behavior and the problem or need this feature addresses]

## Scope *(mandatory)*

### In Scope

- [Capability delivered by this feature]

### Out of Scope

- [Related problem or capability this feature explicitly does not address]

## User Scenarios & Testing *(mandatory)*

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
  ACTION REQUIRED: Replace with the edge cases for this feature. Consider HPC-DME specifics:
  very large files/collections, long-running transfers, archive types (S3-compatible, Glacier/
  deep archive, POSIX), partial failure across iRODS/Oracle/archive, server restart mid-task,
  permission denied, concurrent requests on the same path.
-->

- What happens when [boundary condition]?
- How does system handle [error scenario]?

## Requirements *(mandatory)*

<!--
  ACTION REQUIRED: The content in this section represents placeholders.
  Fill them out with the right functional requirements.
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
  level of "what" here; the plan gives exact properties, scripts and ordering. Write "None" for
  items that do not apply.
-->

- **Configuration**: [New or changed settings, per-environment values, archive/DOC configuration]
- **Data migration**: [Changes to existing records or schema, backfill of existing data]
- **Infrastructure**: [New servers, VMs, storage, network access, external accounts or credentials]
- **Deployment**: [Components affected (API, scheduler, scheduler-migration, web, CLI) and any required ordering]

## Documentation Impact *(mandatory)*

<!--
  Constitution "Documentation (doc/)": the API specification MUST be updated for new or changed
  endpoints; guides SHOULD be updated for user-visible or operational changes. Remove rows that
  do not apply.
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
  configuration, existing archives, user permissions).
-->

- [Assumption about users, scope, data or environment]

## Constraints

<!--
  Rules or limits on how the feature works or is built, e.g. must not change existing CLI
  output, must work with existing Cloudian/VAST/AWS archives, must not require downtime.
  Remove the section if none.
-->

- [Constraint]
