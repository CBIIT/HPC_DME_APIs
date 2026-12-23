---
name: hpc-pre-review
description: 'Self-review an HPC DME (CBIIT/HPC_DME_APIs) feature branch before opening or pushing a PR, so GitHub Copilot code review finds little. Checks the branch diff against the constitution and the review guardrails that past Copilot reviews raised (secret leakage via exception causes/messages, runtime reload atomicity and resource cleanup, config validation, rollout/rollback/rotation coverage, operator runbook robustness, doc/code drift, unverified commands, missing failure-path tests), verifies the Copilot instruction copies are in sync, and reports findings in chat. Runs as a mandatory after_implement/after_converge hook or on demand. Offers fixes but never edits without asking. Use when the user asks to pre-review, self-review, or check a branch before a PR or push.'
---

# HPC-DME Pre-Review

Reviews the current feature branch the way GitHub Copilot code review does, using the rules in
`.github/instructions/*.instructions.md`, `.github/copilot-instructions.md` and the constitution,
and reports findings **before** the PR is opened or updated. It is read-only unless the user
accepts a proposed fix.

## User Input

```text
$ARGUMENTS
```

## Step 1 — Resolve scope

Run from the repository root (`git rev-parse --show-toplevel`).

1. Base branch: from the input; otherwise the PR base (`gh pr view --json baseRefName -q .baseRefName`);
   otherwise the newest release branch on origin:
   `git ls-remote --heads origin 'releases/*' | sed 's#.*refs/heads/##' | grep -E '^releases/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1`.
   `<base>` is always the branch name without `origin/` (e.g. `releases/3.33.0`). Fetch it first
   (`git fetch origin <base> --quiet`).
2. Diff: `git diff --stat origin/<base>...HEAD` plus uncommitted changes (`git status --porcelain`).
3. Feature directory: from the input; otherwise `feature_directory` in `.specify/feature.json`;
   otherwise `specs/HPCDATAMGM-<id>` from the branch name. It may not exist (bug fixes).
4. Read the constitution, `.github/copilot-instructions.md`, and every
   `.github/instructions/*.instructions.md` whose `applyTo` matches a changed path.

## Step 2 — Mechanical checks (run them, don't guess)

1. Instruction copies: `.github/scripts/sync-copilot-instructions.sh --check`. If it fails, the fix
   is to run the script without `--check`.
2. Commands in changed Markdown (`specs/**`, `.specify/bugs/**`, PR description if a PR exists):
   list every build/test/grep/curl/AWS CLI/SQL command. Run the safe, local ones as written (Maven,
   grep, git). For commands that need an environment (AWS, curl to servers, SQL), check them
   statically: correct HTTP verb per the contract, IAM actions allowed by the documented policy,
   stop-on-failure, not-found handling, secrets kept out of argv/output.
3. If `src/hpc-server` changed and no full build ran on this commit, run the affected modules from
   the server project directory (the repository root has no Maven POM):
   `(cd src/hpc-server && mvn -B -q -pl <modules> -am package)` (JDK 21) and report the result.
4. Drift sweep: for each behavior changed in the diff (new/renamed classes, methods, properties,
   secret names, error types, ordering of steps), grep the feature directory, Javadoc in the diff,
   `src/*/.github/copilot-instructions.md` and the PR description for statements that now
   contradict the code.

## Step 3 — Guardrail review of the diff

Delegate the diff review to a `code-review` agent (one call) with the diff range, the matching
instruction files, and this checklist. Ask for findings with file:line, the rule, and a concrete
fix. Then add your own findings from Step 2.

| # | Check | Examples of findings |
|---|-------|----------------------|
| A | Secret leakage | driver/SDK/parser exception kept as cause or its message logged; secret-payload keys echoed; `toString` with values logged; secret read but unused; secrets on argv/history/output; unsalted hashes |
| B | Runtime state change | published before validation; several fields/maps instead of one snapshot; DB row committed before the reload is validated; lazy pool/connection treated as validated; restart when unchanged; replaced driver/pool/client not closed; no `DisposableBean`; untargeted records lose existing behavior |
| C | Config/secret validation | blank, padded or `< Configure Me >` values accepted; value not checked against the target system's rules; key validated differently from how it is used; "missing" vs "wrong type" messages |
| D | Diagnostics | one message reused for different failures; SQL state/error code lost behind a wrapper; property or secret name missing from the error |
| E | Rollout/rollback | coexistence with the previous release, shared resources across environments, rollback window, rotation with in-flight work, cleanup gating, per-WAR pick-up missing from spec/plan or contradicted by code |
| F | Operator procedures | logic-heavy shell in Markdown; no stop on failure; non-NotFound errors treated as absent; IAM/verb mismatch; not idempotent; no read-back; properties precedence/overrides ignored; broad greps |
| G | Drift | spec/plan/research/data-model/contracts/quickstart/tasks/Javadoc/instructions/PR description describe old behavior; counts and evidence stale |
| H | Build/test wiring | `-pl` without `-am`, `test`/`compile` instead of `package`; Spring XML mocks without `type="java.lang.Class"` or missing beans for `@Autowired` fields; Postman requests without assertions |
| I | Tests | failure guarantees without a test (fail closed, previous state kept, retry after failure, no-op); redaction asserted only on `getMessage()` |
| J | Conventions | Javadoc completeness, declaration order, layering, integration isolation, properties in all three WAR files |
| K | Reuse & extensibility (Principle IX) | copied or near-duplicate logic/SQL/validation/constants where an existing helper exists or one should be extracted; new `if`/`switch` branches on a type (transfer type, integrated system, search source) instead of a new implementation registered in a Spring map/`EnumMap`; behavior change to a shared interface/base class where an extension point would serve |

## Step 4 — Report

Print a compact report in chat:

```text
Pre-review: <branch> vs origin/<base> (<n> files)
Instruction copies: in sync | OUT OF DATE (<files>)
Commands run: <n> ok, <n> failed (<which>)
Build: <result or "not run">
Findings: <n> (<n> high)
| # | Cat | File:line | Finding | Proposed fix |
```

Mark a finding **high** when it can leak a secret, break a running environment or rollback, or
leaves docs contradicting code. Then use `ask_user`: "Apply the proposed fixes?" with choices
`["Apply all", "Apply high only", "Pick individually", "No"]`. When fixing, fix the pattern
everywhere it occurs (all files and every stacked branch that contains it), add a test when the
finding is testable, and update the artifacts that describe the changed behavior in the same
commit. Never commit or push without asking.

If invoked by a hook (an `EXECUTE_COMMAND: hpc-pre-review` line), run it without asking first; it
is read-only until the user accepts fixes.
