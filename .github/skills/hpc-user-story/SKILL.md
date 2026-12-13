---
name: hpc-user-story
description: 'Draft, refine or split HPC DME (CBIIT/HPC_DME_APIs) Jira user stories in project HPCDATAMGM using the team story format (As a / Background / Scope / Acceptance Criteria / Tech Notes / Operational Impact / Open Questions / Dependencies), ready as input to /speckit-specify. Creates a standalone User Story by default; creates an Epic only when several stories depend on each other. Always shows the draft and asks before creating or updating Jira. Use when the user asks to write/create/draft/refine/rewrite/split a user story, Jira story or epic.'
---

# HPC-DME User Story

Writes Jira user stories in `HPCDATAMGM` that serve as the **input** to the Spec Kit flow
(`/speckit-specify` → `/speckit-plan` → …, see `specs/README.md`). A story says **what** and
**why**, and records the decisions already made. It leaves the **how** to `/speckit-plan`.

## User Input

```text
$ARGUMENTS
```

## Step 1 — Decide what to produce

Pick the mode from the input:

| Input | Mode |
|---|---|
| A description of a change, no Jira key | **New story**: one standalone User Story, with no epic. This is the common case. |
| A request for several stories that depend on each other (one must ship before another) | **Epic + stories**: create an Epic, its stories, and the `Blocks` links between them. |
| An existing story key (e.g. `HPCDATAMGM-1234`) | **Refine**: rewrite that story in the team format, keeping its intent. |
| An existing epic key plus a description | **Add to epic**: a new story under that epic. |
| A request to split or fold stories | **Split / fold**: move the scope between the stories, update the cross-references, and create an epic only if the result has dependent stories and has no epic yet. |

Create an epic only for a set of interdependent stories. Independent stories stay standalone even
if they are related; use a `Relates` link instead. If it's unclear whether the stories depend on
each other, ask.

## Step 2 — Gather context

1. **Jira.** Read the issue, its epic (`customfield_12350`, Epic Link) and the linked issues:
   `jira_get_issue` with `fields=summary,description,issuetype,priority,issuelinks,customfield_12350`.
   For an epic, read every story in it (`jira_search` with JQL `"Epic Link" = <key>`).
2. **Code and configuration (for Background).** Analyze the codebase, together with the user's
   input, to find the current state that is relevant to the proposed change, with exact names:
   - the properties in the 3 properties files (API server, scheduler, scheduler-migration, see
     `src/hpc-server/.github/copilot-instructions.md`)
   - enums and XSD types
   - tables and columns (DDL in `hpc-dao-impl/src/main/scripts/schema/`)
   - the classes, modules and endpoints involved

   Use grep/view; don't guess names. For a purely new feature with little existing code, look
   instead at the functional areas it extends or unlocks.
3. **Technical direction (for Tech Notes).** Tech Notes come primarily from the user: the key
   technical and architecture guidelines and directions they want followed. They include
   constraints (what must or must not be done) and any other guidance from the architect or
   developers (preferred approach, components or patterns to use or reuse, naming rules). Take them from the
   input; if the input has none, ask once with ask_user ("Any technical or architecture direction
   for this story?"). Don't invent design decisions. You may suggest notes found during analysis
   (e.g. a constitution rule that applies), but label them as suggestions in the draft for the user
   to keep or drop.
4. **Constitution.** Check `.specify/memory/constitution.md` (module layering, vendor SDKs only in
   `hpc-integration-impl`, properties in all 3 files, a migration script for every schema change).
   If the user's direction conflicts with it, point that out in the draft.
5. **Never read secret values.** Read only key names, structure and property names.

## Step 3 — Draft

### Story template

```markdown
As a <role>, I want <capability>, so that <benefit>.

## Background

<Current state relevant to the change, from code analysis and the user's input, with exact property, table, enum and class names. For a new feature: the functional areas it extends or unlocks. No decisions, no proposals.>

## Scope

**In:**
- <item>

**Out:**
- <item> (HPCDATAMGM-<id> when another story covers it)

## Acceptance Criteria
1. **Given** <precondition>, **when** <action>, **then** <observable outcome>.

## Tech Notes
- <constraint or technical/architecture direction from the user, and why>

## Operational Impact
1. <step done per environment, in order>
1. Optional: <step>. <what it depends on or what depends on it>

## Open Questions
- <question>, e.g. <candidate answer>

## Dependencies

Blocks: HPCDATAMGM-<id>. Related: HPCDATAMGM-<id>.

**Spec:** [specs/HPCDATAMGM-<id>/spec.md](https://github.com/CBIIT/HPC_DME_APIs/blob/features/HPCDATAMGM-<id>/specs/HPCDATAMGM-<id>/spec.md) on branch `features/HPCDATAMGM-<id>`. The spec becomes authoritative once created; this ticket is its input.
```

**Mandatory content:** the "As a…" opener, **Background** and **Acceptance Criteria**. Every other
section keeps its heading but may be empty. An empty section must say so explicitly, to show it is
intentionally blank: `N/A` when the section doesn't apply (e.g. Operational Impact with no
deployment, configuration or data steps), `None.` when it applies but has nothing yet (e.g. no
Tech Notes, Open Questions or links). Never drop a heading. Always include the **Spec** line under
Dependencies, after `None.` if there are no links.

### Epic template

```markdown
**Goal:** <one sentence: the end state>

## Background

<Current state, plus a short summary of the decisions that apply to every story. The details stay in the stories.>

## Stories
- HPCDATAMGM-<id>: <one line; note when it establishes something the others reuse>

## Done when
- <verifiable end state>
```

### Section rules

- **Opener.** Start with "As a…" (or "As an…"). Never put a "Story:" label or heading before it.
- **Background** documents the current state relevant to the change, built from code analysis
  combined with the user's input. For a purely new feature, describe the functional areas it
  extends or unlocks. Anything decided, required or proposed goes in Tech Notes, Acceptance
  Criteria or Scope.
- **Scope.** Use "In" and "Out" lists. Every "Out" item covered by another story names that story's
  key. Name the exact properties, enum values, tables and columns that are added or removed (e.g.
  "Removal of the `x.y.enabled` property, the switch that …").
- **Acceptance Criteria:**
  - Numbered Given/When/Then, each with an outcome a tester can observe.
  - Cover the happy path, every on/off configuration both ways, "not configured", and failure cases
    (missing, malformed or unreachable).
  - Say what stays unchanged for things outside the scope.
  - Error messages name the system, item or field, and never a secret value.
  - If an AC is not something a person could check, reword it in plain terms or remove it.
- **Tech Notes** (never call this section "Constraints"; it includes them and more):
  - Primarily the user's key technical and architecture guidelines and directions, each with its
    reason; no class or method design. This covers constraints (e.g. no fallback, no downtime,
    must work with existing archives) and any other architect/developer guidance (e.g. the
    approach to take, components or patterns to use or reuse, naming rules). Suggestions from analysis are marked as such until the user
    accepts them. `None.` if the user has none.
  - When the name of something isn't decided, state the rule it must follow (e.g. "comes from an
    existing property that identifies the environment, otherwise a new property").
  - State what is deliberately not done ("no fallback…", "no schema change…").
  - Point to other stories that reuse something this story establishes.
- **Operational Impact.** Numbered steps, done per environment, in order:
  - Before deploying, then deploy and verify, then clean up.
  - Start optional steps with "Optional:" and say what they depend on.
  - Optional steps are not delivered as code or release migration scripts.
- **Open Questions.** Only real open decisions, each with a candidate answer. Answered questions
  move into Tech Notes or ACs; when the last one is answered, the section says `None.`
- **Style:**
  - Plain, short sentences. Exact identifiers in backticks.
  - No `{` or `}` in inline code (Jira wiki macros).
  - Spell out "the 3 apps (API server, scheduler, scheduler-migration)" the first time.
  - Never include credentials, hosts with secrets, or personal paths.

### Splitting and consistency

- Make each story independently deliverable and deployable. Order dependent stories with `Blocks`.
- One story owns each shared decision (e.g. a naming convention or format). The other stories
  reference it by key instead of repeating it.
- When the user changes a decision that other stories in the same epic depend on, list the stories
  affected and update them in the same pass (after approval).

## Step 4 — Review the draft with the user

Show the complete draft(s) in chat, each headed by its metadata:

- Project `HPCDATAMGM`
- Issue type: `User Story` or `Epic`
- Summary: short, outcome-focused
- Priority: leave it to the Jira default unless the user gives one
- Assignee: the requesting user unless told otherwise
- Epic, if any
- Links

Then ask with ask_user:

- Question: "Create/update these issues in Jira?"
- Choices: `["Yes", "Revise"]`

Apply feedback directly and show only what changed. Use ask_user only for real behavioral or scope
decisions, one question at a time. Write nothing to Jira until the user answers Yes.

## Step 5 — Write to Jira

Send descriptions as **Markdown** (the MCP converts them to Jira wiki markup). An update always sends
the **full** description, because `fields.description` replaces the whole description.

- **Epic** (create it first): `jira_create_issue` with `project_key=HPCDATAMGM`,
  `issue_type=Epic` and `additional_fields={"customfield_12351": "<Epic Name>"}`. Epic Name is a
  short form of the summary.
- **Story:** `jira_create_issue` with `issue_type=User Story`. Create dependent stories in
  dependency order.
- **Epic link:** `jira_link_to_epic`.
- **Dependencies:** `jira_create_issue_link` with `link_type=Blocks`. `inward_issue_key=A` and
  `outward_issue_key=B` means "A blocks B". Use `Relates` for related stories that don't depend on
  each other.
- **Cross-references to new keys:** keys aren't known until the issues are created. After creating
  them, update each description again, replacing the placeholders with the real keys, the Spec
  link's `<id>`, and the epic's Stories list.
- **Refine:** `jira_update_issue` with `fields={"description": "...", "summary": "..."}`.

## Step 6 — Verify and report

1. Read each issue back with `jira_get_issue`. Check that:
   - the description starts with "As a…" (or "**Goal:**" for an epic);
   - all sections are present and in order, and empty ones say `N/A` or `None.`;
   - the epic link and the `Blocks` links are set.
2. When reading, Jira turns `HPC_DME_APIs` into `HPC*DME*APIs`, so the Spec link looks broken. If
   you resend a description that was read from Jira, change it back to `HPC_DME_APIs` first.
3. Large tool responses are saved to a temp file. Parse them with
   `json.JSONDecoder().raw_decode`, then delete the file.
4. Report each key with its link `https://tracker.nci.nih.gov/browse/<key>`, and the next step:
   create `features/HPCDATAMGM-<id>` from the active `releases/X.Y.Z` branch, then run
   `/speckit-specify HPCDATAMGM-<id>`.

## Rules

- Never create or modify Jira issues without the user's Yes in Step 4.
- Never put secret values, tokens or passwords in a story, and never read them.
- Never delete Jira issues from this skill. If folding leaves an empty story, recommend closing it
  and let the user do it.
- Don't create repository files: the story lives in Jira, and the spec is created later by
  `/speckit-specify`.
