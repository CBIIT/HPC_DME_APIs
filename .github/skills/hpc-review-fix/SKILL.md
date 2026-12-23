---
name: hpc-review-fix
description: 'Work through GitHub Copilot (and human) PR review feedback on HPC DME (CBIIT/HPC_DME_APIs) pull requests, including stacked PRs. Collects unresolved review threads and concerns raised only in review summaries, classifies them, fixes each by pattern across all files and stacked branches, adds tests, syncs spec/plan/docs/PR description, runs the build, pushes after approval, merges fixes up the stack, then replies with the commit and resolves the threads. Use when the user asks to check/handle/address/fix review comments on a PR.'
---

# HPC-DME Review Fix Loop

Handles review feedback so each round closes the whole class of issue, not just the comment.

## User Input

```text
$ARGUMENTS
```

## Step 1 — Collect

Run from the repository root. PR numbers come from the input; otherwise the PR of the current
branch (`gh pr view --json number`). For each PR:

1. Unresolved threads (GraphQL `pullRequest.reviewThreads`, `isResolved=false`, with `id`,
   `comments{databaseId,path,line,body,author}`).
2. All review summaries (`gh api --paginate repos/CBIIT/HPC_DME_APIs/pulls/<n>/reviews`), not only
   those after the last push: Copilot often raises a concern only in the summary text (no thread),
   and a push doesn't fix it. Treat each such concern as a finding unless the current code shows it
   is resolved, and say which.
3. Stack: find which PR branches contain which (`git merge-base --is-ancestor`), so a fix lands in
   the lowest branch that has the code and is merged upward.

If nothing is open, say so and stop.

## Step 2 — Triage

For each finding give: PR, file:line, category (A–J as in `/hpc-pre-review`), verdict
(valid / partly valid / not valid, with the reason), and the planned fix. Before fixing, search for
the same pattern elsewhere: all files in the feature, the other PRs in the stack, the spec
artifacts, Javadoc and `src/*/.github/copilot-instructions.md`. Show the triage table and ask
(`ask_user`) whether to proceed, unless the user already said to fix them.

For a finding judged not valid, draft a short reply that explains why; post it only after the user
agrees.

## Step 3 — Fix

1. Fix in the lowest stacked branch that contains the code (use its worktree if one exists).
2. Fix every occurrence of the pattern, add or extend a unit test when testable (failure paths,
   whole exception chain for redaction), and update every artifact that describes the changed
   behavior: spec, plan, research, data-model, contracts, quickstart, tasks, Javadoc, Copilot
   instructions (then `.github/scripts/sync-copilot-instructions.sh`).
3. Run the affected project's documented checks from its project directory. For hpc-server, run
   `(cd src/hpc-server && mvn -B -q -pl <modules> -am package)` from the repository root (JDK 21).
   Run any commands you changed in Markdown, using a stub harness for shell snippets that cannot
   run here.
4. Run `/hpc-pre-review` on the branch and fix new findings.
5. Commit as `HPCDATAMGM-<id>: <summary>` with the Copilot co-author trailer. Stage paths
   explicitly (some files under `target/` are tracked; never `git add -A` or delete `target/`
   directories blindly). Ask before pushing.

## Step 4 — Propagate, reply, resolve

1. Push, then merge the fixed branch into each PR branch above it in the stack (no rebase or force
   push), rerun the affected build there, and push.
2. If test counts or validation evidence changed, update the PR description(s).
3. Reply to each thread with the commit SHA and a one-line description of the fix
   (`gh api repos/CBIIT/HPC_DME_APIs/pulls/<n>/comments/<id>/replies -f body=...`), then resolve it
   (GraphQL `resolveReviewThread`). For summary-only findings, mention the fix in a PR comment only
   if the user asks.
4. Report: findings fixed per PR, commits, build/test results, and anything left for a human.
