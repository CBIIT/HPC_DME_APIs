---
name: hpc-design-doc
description: 'Generate (or regenerate) the optional HPC DME Word design document for a Spec Kit feature from its spec.md and plan.md, using doc/development/DME Design Doc Template.docx, into doc/development/HPCDATAMGM-<id> - <title>.docx with a new Version History row. Triggered by the after_plan hook (asks the user first) or run directly. Use when the user asks to generate/update/refresh the design doc for a feature.'
---

# HPC-DME Design Document Generator

Builds the Word design document for a feature from the Spec Kit artifacts, using the team template
`doc/development/DME Design Doc Template.docx`. `spec.md` and `plan.md` (plus `data-model.md` and
`contracts/*.md` when present) are the **source of truth**; the design doc is a generated view of
them, laid out like the team's existing design documents.

## User Input

```text
$ARGUMENTS
```

## Step 1 — Ask first when triggered by a hook

If this skill was invoked by a Spec Kit hook (e.g. the `after_plan` hook from `/speckit-plan`, an
`EXECUTE_COMMAND: hpc-design-doc` line), **ask before doing anything** using the ask_user tool:

- Question: "Generate the Word design document for <feature> in doc/development/?" (say "Update"
  instead of "Generate" if a `doc/development/HPCDATAMGM-<id>*.docx` already exists)
- Choices: `["Yes", "No"]`

If the user answers No, report "Design document skipped; run /hpc-design-doc later to generate it."
and stop. If the user invoked this skill directly, do not ask — proceed.

## Step 2 — Resolve the feature

Run from the repository root (`git rev-parse --show-toplevel`).

1. Use a feature directory given in the user input, if any.
2. Otherwise read `feature_directory` from `.specify/feature.json`.
3. Otherwise derive `specs/HPCDATAMGM-<id>` from the branch name `features/HPCDATAMGM-<id>`.
4. Otherwise ask the user for the Jira key.

`spec.md` and `plan.md` must exist in the feature directory; if `plan.md` is missing, tell the user
to run `/speckit-plan` first and stop.

## Step 3 — Generate

The script needs `python-docx` and `markdown-it-py`. Install them in a per-user virtual environment
outside the repository (never in the repo, never globally, never in a shared directory such as
`/tmp`):

```bash
set -euo pipefail
VENV="${XDG_CACHE_HOME:-$HOME/.cache}/hpc-design-doc-venv"
if [ ! -x "$VENV/bin/python" ]; then python3 -m venv "$VENV"; fi
"$VENV/bin/python" -m pip install -q -r .github/skills/hpc-design-doc/scripts/requirements.txt
"$VENV/bin/python" -m pip check
"$VENV/bin/python" .github/skills/hpc-design-doc/scripts/generate_design_doc.py \
  --feature-dir specs/HPCDATAMGM-<id> [--description "<what changed>"]
```

The shell exits on any setup failure; do not run the generator with an older environment if venv
creation, dependency installation or `pip check` fails.

Options: `--description` sets the Version History "Description of Change" (default: "Initial
version generated from spec.md and plan.md" / "Regenerated from spec.md and plan.md"); `--author`
overrides "Implemented By" (default `git config user.name`); `--output` and `--template` override
the paths.

The script prints `OUTPUT=<path>` and `VERSION=<n>`. It:

- starts from the template every time and fully overwrites the output;
- reuses an existing `doc/development/HPCDATAMGM-<id>*.docx` (even if renamed), otherwise writes
  `doc/development/HPCDATAMGM-<id> - <spec title>.docx`;
- keeps the previous Version History rows (including Approved By / Approval Date) and appends a
  new version (1.0, then +0.1);
- fills the title page and page header, renders the Markdown (headings, lists, tables, code,
  links, quotes) with the template's styles and heading numbering, and rebuilds the table of
  contents;
- turns off the template's Track Changes and asks Word to update fields on open, so the TOC and
  page numbers refresh without showing up as revisions.

Section mapping (plan headings come from `.specify/templates/overrides/plan-template.md`):

| Design doc section | Source |
|---|---|
| 1.1 Purpose | generated (Jira link, source-of-truth note) |
| 1.2 Background, 1.3 Scope, 1.4 Assumptions | spec.md |
| 1.5 Constraints | spec.md `## Tech Notes` (constraints plus other technical guidance; `## Constraints` in older specs) |
| 2.1 Hardware Architecture, 2.2 Software Architecture | plan.md `### Architecture` → `####` headings |
| 3.1 Overview | plan.md `## Summary` |
| 3.2 Detailed Design … 3.5 System Integration | plan.md `### Detailed Design`, `### API Design`, `### User Interface Design`, `### System Integration` |
| Failure Handling & Recovery, Security, Configuration & Deployment, Rollout, Rollback & Coexistence | plan.md (only if present) |
| 4.1 Database Objects, 4.2 Stored Programs, Migration Scripts | plan.md `### Database Design` → `####` headings |
| 5 Appendix | data-model.md, contracts/*.md, references |

Missing sections get a short default (e.g. *No API changes.*).

## Step 4 — Verify and report

1. Check the result as text: `textutil -convert txt -stdout "<output>.docx"` (macOS) or
   `pandoc -t plain "<output>.docx"`. Confirm the title, version, Version History, table of
   contents, and that sections 2–4 contain the plan's design (not just defaults).
2. Report the output path and version, and list any important sections that came out empty so the
   user can fill in the spec/plan and regenerate.
3. Tell the user that Word asks to update the fields in the document when it is opened; answer
   **Yes** so the table of contents gets page numbers.

## Rules

- Never edit the generated design doc by hand; change spec.md/plan.md and regenerate.
- Never modify `doc/development/DME Design Doc Template.docx` from this skill.
- Never put credentials or secrets in the document.
- Do not commit unless the user asks; the design doc belongs on the feature branch with the spec.
