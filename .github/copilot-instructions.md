# HPC-DME Repository – Copilot Instructions

Monorepo for NCI's HPC Data Management Environment (HPC-DME). Projects live under `src/`:
`hpc-server` (REST API – see `src/hpc-server/.github/copilot-instructions.md`), `hpc-web` (web UI),
`hpc-cli` (CLI), plus `hpc-test`, `hpc-postman`, `hpc-jmeter`. Shared `utils/`, `scripts/`, and
`doc/` are at the repository root.

Project-specific instructions (open the project folder in the IDE to pick them up):
`src/hpc-server/.github/copilot-instructions.md`, `src/hpc-web/.github/copilot-instructions.md`,
`src/hpc-cli/.github/copilot-instructions.md`. GitHub Copilot code review and the cloud agent read
only the root `.github/`, so each is mirrored to `.github/instructions/<project>.instructions.md`
(`applyTo: src/<project>/**`). Edit the project file, then run
`.github/scripts/sync-copilot-instructions.sh` and commit both; never edit the generated copies.
Rules for spec artifacts and runbooks are in `.github/instructions/specs.instructions.md`.

Never add a blanket `*.jar` pattern to `.gitignore` (e.g. when `/speckit-implement` checks ignore
files): the CLI jars in `utils/hpc-client/` and `utils/hpc-client/lib/` are committed. Scope Java
ignores to build output such as `target/`.

## Java Coding Instructions

- Preserve the established declaration order and grouping of constants, fields, constructors,
  initialization hooks, and methods. Add declarations to the appropriate existing section; do not
  reorder unrelated declarations. Place private helper methods after non-private methods, at the end
  of the method declarations, while retaining constructors and lifecycle hooks in their established
  sections. Do not reorganize existing classes that deviate unless asked.
- Every handwritten Java method, including private methods, must have complete Javadoc. Describe
  its purpose, document every parameter with `@param`, the return value with `@return` for non-void
  methods, and every declared exception with `@throws`. Keep the documentation accurate when the
  signature or behavior changes. Do not add `@return` to void methods or invent parameters, return
  values, or exceptions. Methods annotated `@Override` that implement an interface are documented on
  the interface method, not repeated on the implementation.
- Preserve each file's existing indentation (tabs or spaces) and formatting; do not reformat code
  you are not changing.
- Don't repeat yourself (constitution Principle IX): before adding logic, SQL, validation, mapping
  or constants, search for an existing helper, base class or query and reuse or extend it. Never
  copy non-trivial logic into a second place; extract it into a shared method or class in the
  lowest layer every caller may use.
- Open–closed (constitution Principle IX): add behavior that varies by a type (archive/transfer
  type, integrated system, auth provider, search source) as a new implementation of an existing
  interface registered in Spring (XML map or `EnumMap`), not as a new `if`/`else` or `switch` branch
  on the type in existing callers. Extend shared, stable classes rather than changing their
  behavior, except for bug fixes.

## Review-Ready Changes

Past PR reviews repeatedly flagged the same classes of issue; avoid them up front (constitution
Principles IV, V, VIII and Development Workflow).
- Secrets never leave the process: not in logs, error messages, exception causes (driver/SDK
  exceptions can carry credentials), echoed input, command lines, shell history, printed hashes
  or generated values printed to the terminal (write them to an owner-only file instead).
- Runtime changes (reloads, pool/client swaps) validate before publishing, publish atomically,
  keep the previous state on failure, no-op when unchanged, and close what they replace. When
  they follow a DB write, validate inside the transaction and apply only after the commit, in
  steps that can't fail.
- Designs cover coexistence with the previous release, shared resources across environments,
  rollback, rotation and gated cleanup, not only the end state.
- Shell (in `utils/scripts`, runbooks or Markdown) stops on the first failure, treats only an
  explicit not-found as absent, is safe to re-run, verifies its result, and keeps secrets out of
  argv and output. Non-trivial operator logic is tested code, not shell in Markdown.
- Run every command you document once, as written. Test failure paths, not only success.
- When behavior changes, update every artifact that describes it (spec, plan, data-model,
  contracts, quickstart, Javadoc, instructions, PR description) in the same commit, and fix a
  review finding everywhere the pattern occurs. Run `/hpc-pre-review` before opening or updating
  a PR and `/hpc-review-fix` to handle review comments.

## Postman Collection (`src/hpc-postman`)

- Postman native git-sync layout: collection `postman/collections/HPC Server API/` (one YAML file per request,
  grouped in folders by API area), environments in `postman/environments/` (Local, Dev1, Dev2, UAT1), globals in
  `postman/globals/`.
- Every new or changed hpc-server endpoint must get a matching request (with a working example body) in the
  appropriate folder, in the same feature.
- Use variables (e.g. `{{baseUrl}}`, tokens) – never hard-code hosts, tokens, or passwords, and never commit real
  credentials in environment files.

## Spec-Driven Development (Spec Kit)

- [Spec Kit](https://github.com/github/spec-kit) is initialized at the repository root: shared files
  in `.specify/`, Copilot skills in `.github/skills/speckit-*`. Run its scripts from the repo root.
- The constitution at `.specify/memory/constitution.md` governs every spec, plan, and task list.
- HPC-DME versions of the spec, plan, and tasks templates live in `.specify/templates/overrides/`
  and take precedence over the stock templates in `.specify/templates/`. Edit the overrides; the
  stock templates are replaced when Spec Kit is upgraded. Where the constitution requires tests
  (Principle V), it overrides the `/speckit-tasks` default that tests are optional.
- Feature specs live in `specs/` at the repository root, one directory per Jira issue, named by the
  Jira key only: `specs/HPCDATAMGM-<id>/` (uppercase key; no numeric prefix, no slug).
  `specs/README.md` is the developer guide to the user story and bug fix command flows; keep it
  in sync when skills, hooks, or extensions change.
  - When running `/speckit-specify`, set `SPECIFY_FEATURE_DIRECTORY` to `specs/HPCDATAMGM-<id>`.
    Do not let it auto-generate an `NNN-<short-name>` directory or call
    `.specify/scripts/bash/create-new-feature.sh`.
  - Take the Jira key from the request or from the current branch (`features/HPCDATAMGM-<id>`).
    If neither provides one, ask the user for it before creating anything.
  - If the directory already exists, ask the user before reusing or overwriting it.
  - When the input is a Jira key (or the key plus a short note), read the issue with the Jira MCP
    (`jira_get_issue`, `fields=summary,description,issuelinks`) and use its description as the
    feature description; don't ask the user to paste it. Jira returns `HPC_DME_APIs` as
    `HPC*DME*APIs`; read it as the repo name. Map the story's sections into the spec as described
    in the comments of `.specify/templates/overrides/spec-template.md` (ACs traced as
    "(Jira AC n)", Tech Notes copied word for word as TN-001…, Open Questions as `[NEEDS CLARIFICATION]`).
  - Tech Notes (the team's name for the stock "Constraints") include constraints and any other
    technical and architecture guidance and direction from the architect or developers. The plan
    must follow all of them or record the deviation in Complexity Tracking.
  - Mandatory `after_specify` and `after_plan` hooks run `/hpc-jira-spec-trace`, a read-only chat report
    that every Jira AC is covered and every Tech Note copied (spec) and followed (plan's Tech Notes
    Compliance table). It runs before the design-doc hook; it can also be run on demand.
- Specs and plans are the source of truth for feature design (see the constitution's Documentation
  section). A Word design doc in `doc/development/` (from `DME Design Doc Template.docx`) is
  optional: after `/speckit-plan` an `after_plan` hook (`.specify/extensions.yml`) asks whether to
  generate it; run `/hpc-design-doc` to (re)generate it on demand. Never edit the generated `.docx` by hand.
  To read existing `.docx` references in `doc/`, convert to text, e.g.
  `textutil -convert txt -stdout "<file>.docx"` (macOS) or `pandoc -t plain "<file>.docx"`.
- Spec Kit does not manage git branches here (the git extension is not installed). Branches follow
  `features/HPCDATAMGM-<id>`, created from the active `releases/X.Y.Z` branch.
- Installed Spec Kit extensions (`.specify/extensions/`, hooks in `.specify/extensions.yml`):
  `bug` (official; `/speckit-bug-assess|fix|test` for bugs that don't need a full spec – name the
  slug by Jira key in lowercase, i.e. `.specify/bugs/hpcdatamgm-<id>/`), and community `verify-tasks` (detects
  tasks marked `[X]` with no real implementation) and `reconcile` (amends spec/plan/tasks after
  accepted implementation drift); the last two are offered as optional `after_implement` /
  `after_converge` hooks. A mandatory `after_implement` / `after_converge` hook also runs
  `/hpc-pre-review` (read-only self-review before the PR). Community extensions are unverified:
  review the source and install a pinned release tag (`specify extension add --from <tag zip>`)
  with the repo's Spec Kit version.
- When `/speckit-verify-tasks-run` checks for dead code, also search Spring XML
  (`*-beans-configuration.xml`, `WEB-INF/**/*.xml`) and XJB/XSD bindings under `src/` (never
  `target/`), not only source files:
  many `Hpc*Impl` classes (DAOs, proxies, services, REST impls, scheduled tasks) are referenced
  only by `<bean class="...">` and injected through their interfaces, so a reference in Spring XML
  counts as wired.

## Shared Copilot Skills

Team skills live in `.github/skills/` (repo-wide) and `src/<project>/.github/skills/` (project-specific).
Edit them in the repo; never put credentials, personal paths, or personal aliases in a skill.

| Skill | Location | Purpose |
|---|---|---|
| `speckit-*` | `.github/skills/` | Spec Kit workflow (specify, clarify, plan, tasks, analyze, implement, …) and extension commands (`speckit-bug-*`, `speckit-verify-tasks-run`, `speckit-reconcile-run`) |
| `hpc-deploy` | `.github/skills/` | Jenkins build + deploy of API/Web to DEV1, DEV2, UAT (never PROD); needs a `jenkins` MCP server |
| `hpc-release-branch` | `.github/skills/` | Cut `releases/X.Y.Z`, bump all versions, refresh `utils/hpc-client` jars |
| `hpc-pydeps-review` | `.github/skills/` | Review and test Dependabot/pip `requirements.txt` PRs |
| `hpc-user-story` | `.github/skills/` | Draft, refine or split HPCDATAMGM Jira user stories (and epics for dependent stories) in the team format, as input to `/speckit-specify` |
| `hpc-jira-spec-trace` | `.github/skills/` | Read-only report that every Jira AC is covered and every Tech Note followed by the spec/plan (`after_specify`/`after_plan` hooks, or on demand) |
| `hpc-design-doc` | `.github/skills/` | Optional Word design doc generated from a feature's spec/plan (offered after `/speckit-plan`) |
| `hpc-pre-review` | `.github/skills/` | Self-review a branch against the constitution and review guardrails before opening/updating a PR (`after_implement`/`after_converge` hook, or on demand) |
| `hpc-review-fix` | `.github/skills/` | Handle PR review comments: triage, fix by pattern across stacked PRs, sync docs, reply and resolve |
| `hpc-cli` | `src/hpc-cli/.github/skills/` | Build, run, and smoke-test the Java CLI |

- The Copilot CLI loads `.github/skills` from the current directory up to the git root.
- The JetBrains Copilot plugin loads only the opened project's `.github/skills`. To get the repo-wide
  skills when a `src/hpc-*` project is open, add the absolute path `<repo root>/.github/skills` under
  Settings → GitHub Copilot → Customizations → Skill File Locations, then start a new Agent chat.
