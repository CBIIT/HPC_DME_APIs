# Spec-Driven Development (SDD) – Developer Guide

How to take a Jira issue from idea to merged PR with [Spec Kit](https://github.com/github/spec-kit)
and GitHub Copilot. The rules behind this flow are in the
[constitution](../.specify/memory/constitution.md); this guide covers which commands to run and in
what order.

- **User story / feature**: full flow; artifacts go in `specs/HPCDATAMGM-<id>/` (this folder).
- **Bug fix**: lighter flow; reports go in `.specify/bugs/hpcdatamgm-<id>/`.

Commands are Copilot skills. Type them in Copilot CLI or JetBrains Agent chat
(e.g. `/speckit-plan`). Each command shows a prompt for the next optional step when it finishes.

## Before you start

1. Make sure there is a Jira issue in `HPCDATAMGM` (story issue type: **User Story**). Use
   `/hpc-user-story <what and why>` to draft it (or `/hpc-user-story HPCDATAMGM-<id>` to refine one)
   in the team format; it creates an epic only when several stories depend on each other.
2. Create a branch `features/HPCDATAMGM-<id>` from the active `releases/X.Y.Z` branch.
3. Start Copilot from the repo root, or from a `src/hpc-*` project. In JetBrains, add
   `<repo root>/.github/skills` under *Settings → GitHub Copilot → Customizations → Skill File
   Locations* so the `speckit-*` skills appear.
4. If you open a single `src/hpc-*` project in IntelliJ, add `specs/` as a module so you can read
   and review specs there (one time per project):
   1. **File → New → Module from Existing Sources…**
   2. Select `<repo root>/specs` and click **Open**.
   3. Choose **Create module from existing sources**, click **Next** through the remaining
      screens (no source roots are found), then **Create**/**Finish**.

   `specs` then appears in the Project tool window. The generated `specs/specs.iml` is
   git-ignored. If a Maven reimport removes the module, add it again.
5. Commit artifacts (`specs/...`, `.specify/bugs/...`) along with the code. They are the
   permanent design record and are never deleted.

## Which flow?

| Situation | Flow |
|---|---|
| New feature, enhancement, or User Story | User story flow |
| Bug that restores intended behavior within existing design (no API contract, schema, or property change) | Bug fix flow |
| Bug whose fix changes an API contract, DB schema, configuration properties, or spans several layers | User story flow (Jira type can stay Bug) |
| Trivial change (typo, log message, dependency bump) | No Spec Kit; normal PR |

## User story flow

| # | Command | Required? | What it does | Output |
|---|---|---|---|---|
| 1 | `/speckit-specify HPCDATAMGM-<id>` | Yes | Writes the feature spec (user stories, requirements, success criteria; no tech design). Reads the Jira story itself and maps its sections: ACs become scenarios/FRs tagged "(Jira AC n)", Tech Notes are copied, Open Questions become clarification markers. Add a note after the key for anything not in Jira. | `specs/HPCDATAMGM-<id>/spec.md`, `checklists/requirements.md` |
| 1a | *(hook)* Jira trace | Automatic | `/hpc-jira-spec-trace` reports in chat whether every Jira AC is covered and every Tech Note copied (as TN-xxx), plus scope, open questions and Jira changes since the spec. Offers fixes; edits only if you accept. | Report in chat |
| 2 | `/speckit-clarify` | Recommended | Asks up to 5 targeted questions about gaps and writes the answers into the spec. | Updated `spec.md` |
| 3 | `/speckit-plan <tech notes>` | Yes | Produces the technical design using the team plan template: Constitution Check, Tech Notes Compliance (how the design follows each TN), module/layer design, API, DB, config, deployment ordering. | `plan.md`, `research.md`, `data-model.md`, `contracts/`, `quickstart.md` |
| 3a | *(hook)* Jira trace | Automatic | `/hpc-jira-spec-trace` reports in chat that every Tech Note is followed (or its deviation recorded in Complexity Tracking) and every Jira AC is handled by the design. Run it again any time, e.g. after `/speckit-tasks` to also trace ACs to tasks. | Report in chat |
| 3b | *(hook)* design doc | Optional | After the plan, you're asked whether to generate the Word design doc (`/hpc-design-doc`). Never edit it by hand; regenerate it. | `doc/development/HPCDATAMGM-<id> - <title>.docx` |
| 4 | `/speckit-checklist <focus>` | Optional | Generates a requirements-quality checklist (e.g. security, API, migration) to review the spec and plan against. | `checklists/<focus>.md` |
| 5 | `/speckit-tasks` | Yes | Breaks the plan into ordered, dependency-aware tasks, including required tests and documentation tasks. | `tasks.md` |
| 6 | `/speckit-analyze` | Recommended | Read-only consistency check across spec, plan, tasks, and constitution. Fix findings before implementing. | Report in chat |
| — | **Review** | Optional | Have a teammate review `spec.md` and `plan.md` (commit and push or open a draft PR) before writing code. | — |
| 7 | `/speckit-implement` | Yes | Executes `tasks.md` phase by phase and marks tasks `[X]`. | Code, tests, docs |
| 7a | *(hook)* pre-review | Automatic | `/hpc-pre-review` self-reviews the branch against the constitution and the guardrails that Copilot code review checks (secrets, runtime changes, rollout/rollback, runbooks, drift, documented commands, failure-path tests) and checks the Copilot instruction copies are in sync. Offers fixes; edits only if you accept. Run it again before every push. | Report in chat |
| 8 | `/speckit-converge` | If needed | Compares the code with the spec, plan, and tasks and appends tasks for anything not built; then run `/speckit-implement` again. | New tasks in `tasks.md` |
| 9 | `/speckit-verify-tasks-run` | Recommended | Run in a **fresh session**. Finds tasks marked `[X]` that have no real implementation (stubs, dead code). Offered as a hook after implement/converge. | Report and walkthrough |
| 10 | `/speckit-reconcile-run <feature path> <what drifted>` | If needed | When implementation deliberately differs from the design and the team accepts it, updates `spec.md`, `plan.md`, and `tasks.md` so the record matches the code. | Updated artifacts |
| 11 | `/hpc-review-fix <PR numbers>` | After each review | Collects unresolved review threads and summary-only concerns, fixes each by pattern (all files, all stacked PRs), adds tests, syncs the artifacts and PR description, then replies and resolves after you approve the push. | Commits, replies |

Then complete the [definition of done](#definition-of-done-both-flows).

> Tip: `/speckit-plan` and later commands find the feature through `.specify/feature.json`, which is
> local and git-ignored. In a new clone or session, name the feature directory in the prompt (e.g.
> "feature `specs/HPCDATAMGM-1234`").

## Bug fix flow

Use the Jira key in lowercase as the slug: `hpcdatamgm-<id>`.

| # | Command | What it does | Output |
|---|---|---|---|
| 1 | `/speckit-bug-assess <Jira key, URL, or pasted report/stack trace> slug=hpcdatamgm-<id>` | Confirms the bug is real, finds the code paths involved, and proposes a fix. Doesn't change code. | `.specify/bugs/hpcdatamgm-<id>/assessment.md` |
| — | **Review the assessment** | If the fix needs an API, schema, or config change, stop and switch to the user story flow. | — |
| 2 | `/speckit-bug-fix slug=hpcdatamgm-<id>` | Applies the fix, limited to the files in the assessment, and logs any deviations. Ask it to add a **regression test** (constitution Principle V). | Code, test, `fix.md` |
| 3 | `/speckit-bug-test slug=hpcdatamgm-<id>` | Re-runs the reproduction and tests and records the result without overstating it. If the bug isn't unit-testable, record the manual DEV verification here. | `test.md` |

Then complete the [definition of done](#definition-of-done-both-flows).

## Definition of done (both flows)

- `mvn clean install` passes in each changed project (`src/hpc-server`, `src/hpc-web`,
  `src/hpc-cli`).
- New or changed endpoints: update the Postman collection (`src/hpc-postman`) and
  `doc/guides/HPC_API_Specification.docx`.
- Schema changes: add a migration script under
  `src/hpc-server/hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/`.
- Every command written in the spec artifacts, bug reports and PR description has been run as
  written; spec, plan and other artifacts describe the code as built.
- `/hpc-pre-review` reports no open high findings, and the PR description has the final test
  counts.
- Changed `src/*/.github/copilot-instructions.md`: run `.github/scripts/sync-copilot-instructions.sh`
  and commit the regenerated `.github/instructions/` copies.
- Commit message: `HPCDATAMGM-<id>: <Jira summary>`. The PR targets the release branch.
- Deploy to DEV for verification with `/hpc-deploy` (never PROD).

## Other commands

| Command | When |
|---|---|
| `/speckit-constitution` | Amending project principles: via PR with a version bump (see the constitution's Governance section). Not part of feature work. |
| `/speckit-checklist` | Any time you want a focused review checklist for the current feature. |

Spec Kit skills under `.github/skills/speckit-*` are generated and overwritten on upgrade. To change
behavior, edit the templates in `.specify/templates/overrides/`, the constitution, or the `hpc-*`
skills.
