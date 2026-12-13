---
name: hpc-jira-spec-trace
description: 'Read-only traceability check of an HPC DME (CBIIT/HPC_DME_APIs) Spec Kit feature against its Jira user story (HPCDATAMGM). Reports in chat whether every Jira Acceptance Criterion is covered by spec.md, and whether every Tech Note is copied into the spec and followed by plan.md. Runs automatically as an after_specify and after_plan hook, or on demand (e.g. after /speckit-tasks). Offers fixes but never edits without asking. Use when the user asks to check/trace/verify ACs or Tech Notes coverage for a feature.'
---

# HPC-DME Jira Traceability Check

Checks that a feature's Spec Kit artifacts cover its Jira user story (written in the
`/hpc-user-story` format) and prints a confirmation report in chat. It is **read-only**: it never
changes the spec, the plan or Jira unless the user accepts a proposed fix.

## User Input

```text
$ARGUMENTS
```

## Step 1 — Resolve the feature and the story

Run from the repository root (`git rev-parse --show-toplevel`).

1. Feature directory: use one given in the input; otherwise `feature_directory` from
   `.specify/feature.json`; otherwise `specs/HPCDATAMGM-<id>` from the branch
   `features/HPCDATAMGM-<id>`; otherwise ask for the Jira key.
2. The Jira key is the directory name (`HPCDATAMGM-<id>`).
3. Read the story with the Jira MCP: `jira_get_issue` with `fields=summary,description,updated`.
   Jira returns `HPC_DME_APIs` as `HPC*DME*APIs`; ignore that difference. If Jira is unavailable,
   say so and stop (don't check against a guess).
4. Parse the story's numbered **Acceptance Criteria** (AC 1…n, in order), **Tech Notes** bullets
   (in order), **Scope In/Out** items and **Open Questions**. Ignore sections that say `N/A` or
   `None.` Tech Notes are constraints plus other architect/developer technical guidance and
   direction; check all of them, not only the constraints.
5. Read `spec.md`, and `plan.md` if it exists. Also read `tasks.md` if it exists and the user ran
   this skill directly.

Which checks run:

| Artifacts present | Checks |
|---|---|
| `spec.md` only (after `/speckit-specify`) | A. Spec |
| `spec.md` + `plan.md` (after `/speckit-plan`) | A. Spec and B. Plan |
| + `tasks.md` (run directly) | A, B and C. Tasks |

## Step 2 — Checks

### A. Spec vs. Jira

1. **AC coverage.** For each Jira AC n, find the acceptance scenarios, Edge Cases and FRs tagged
   `(Jira AC n)`. Then confirm they really express that AC: the same precondition, action and
   outcome, including every configuration case and error rule it names. Status:
   - ✅ covered
   - ⚠️ partial (tagged, but part of the AC is missing or changed; say what)
   - ❌ missing (no tag, and no untagged requirement expresses it)

   Also list spec tags that point to an AC number that doesn't exist.
2. **Tech Notes.** Each Jira Tech Note appears in the spec's `## Tech Notes` as a numbered item
   (`TN-001`, …) with the same wording. Status: ✅ copied, ⚠️ reworded (show the difference),
   ❌ missing. Spec-only Tech Notes are listed as "added in spec" (fine, but the user should know).
3. **Scope.** Every Jira In/Out item appears in the spec's In Scope / Out of Scope (❌ when missing).
4. **Open Questions.** Each one is either a `[NEEDS CLARIFICATION]` marker, an
   "Open (from Jira)" assumption, or answered in the spec (e.g. after `/speckit-clarify`).
   ❌ when it was dropped.
5. **Jira drift.** If the Jira `updated` time is later than the spec's last commit
   (`git log -1 --format=%cI -- <spec.md>`), or the spec is uncommitted and older than the Jira
   update, warn that the story changed after the spec was written.

### B. Plan vs. Tech Notes and ACs

1. **Tech Notes Compliance.** `plan.md` has a `## Tech Notes Compliance` table with one row per
   spec Tech Note (TN-xxx). For each one, read the plan section it cites and confirm the design
   really follows the note. Status:
   - ✅ followed
   - ⚠️ deviation, recorded in Complexity Tracking with a reason
   - ❌ not followed, missing from the table, or the cited section contradicts it
2. **AC design coverage.** For each Jira AC, name the plan section(s) whose design delivers it
   (e.g. Detailed Design, API Design, Database Design, Configuration). ❌ when no part of the
   design handles it.

### C. Tasks (only when run directly and `tasks.md` exists)

For each Jira AC, list the tasks that implement or test it. ❌ when no task covers it.

## Step 3 — Report in chat

Print the report; don't write it to a file.

```markdown
## Jira traceability: HPCDATAMGM-<id> (<spec | spec + plan | spec + plan + tasks>)

**Result:** ✅ All covered | ⚠️ <n> warnings | ❌ <n> gaps

### Acceptance Criteria
| Jira AC | Spec | Plan | Tasks | Status |
|---|---|---|---|---|
| 1 | US1 scenario 2, FR-003 | Detailed Design § Secret lookup | T012, T018 | ✅ |

### Tech Notes
| TN | Tech Note (short) | In spec | Followed in plan | Status |
|---|---|---|---|---|
| TN-001 | No fallback to properties or DB | ✅ | Detailed Design § Loading | ✅ |

### Other findings
- Scope, Open Questions and Jira drift findings, or "None."
```

Leave out the Plan/Tasks columns for artifacts that weren't checked. Keep each cell short; put
explanations for ⚠️/❌ rows under "Other findings".

## Step 4 — Offer fixes

If there are ⚠️ or ❌ findings, list the proposed fix for each (e.g. "add an Edge Case for Jira
AC 8 to spec.md", "add a TN-004 row to Tech Notes Compliance"). Then ask with ask_user:

- Question: "Apply these fixes to the spec/plan?"
- Choices: `["Apply all", "Let me choose", "No, leave as is"]`

Apply only what the user accepts, then re-run the checks and print the updated **Result** line.
If a gap is really a problem in the Jira story (e.g. an AC that contradicts a Tech Note), say so
and suggest `/hpc-user-story HPCDATAMGM-<id>`; never edit Jira from this skill.

When run as a hook, after the report (and any fixes) return control so the calling command
continues with its next hook or its completion report.

## Rules

- Read-only unless the user accepts a fix; never edit Jira.
- Judge coverage by meaning, not just by tags: a tag on a requirement that doesn't express the AC
  is ⚠️ or ❌.
- Never read or print secret values.
