---
name: hpc-release-branch
description: 'Create an HPC DME (CBIIT/HPC_DME_APIs) release branch and version it end to end: compute the next major (X.Y+1.0) or minor (X.Y.Z+1) version from the base branch (default origin/master), branch releases/X.Y.Z, bump all POMs, align hpc-web api.version and own version, CLI banner, utils/version, rebuild and replace utils/hpc-client jars, then commit and push after approval. Use when the user asks to cut/create a major or minor release branch, bump the release version, or refresh the CLI jars for a new version.'
---

# HPC DME release branch

Automates the repeatable release-cut task for `CBIIT/HPC_DME_APIs`. Scripts live next to this file in `scripts/`; refer to them as `SKILL_DIR/scripts/...` where `SKILL_DIR` is the directory containing this `SKILL.md` (in this repo: `<repo root>/.github/skills/hpc-release-branch`; get the repo root with `git rev-parse --show-toplevel`).

## Inputs

- **Bump type**: `major` or `minor`, or an explicit `X.Y.Z`. If the user gave none, ask (choices: major, minor).
  - Computed from the **base branch's** `src/pom.xml` version `X.Y.Z`:
    - **major** → `X.(Y+1).0` (e.g. 3.33.0 → 3.34.0)
    - **minor** → `X.Y.(Z+1)` (e.g. 3.33.0 → 3.33.1)
- **Base**: defaults to `origin/master` when creating a branch. Use another ref only if the user names one (e.g. "from releases/3.31.0" → `origin/releases/3.31.0`). In bump-only or jar-only mode the base is always `HEAD` (the current branch), so the version is computed from the branch being changed.
- **Mode**: by default create `releases/X.Y.Z`. Otherwise work on the current branch and skip branch creation:
  - **bump-only** (the branch already exists, or the user wants only a version bump): plan with `--base HEAD`. If the new version is not higher than the current branch's version, stop and ask.
  - **jar-only** (refresh the CLI jars without changing the version): plan with `--base HEAD --version <current version>`, and skip step 3.
  - In both modes, ignore the planner's `new branch`, `branch exists` and `CONFLICT` lines.

## What gets versioned (all must equal X.Y.Z)

| Location | Field |
|---|---|
| `src/pom.xml`, `src/hpc-server/**/pom.xml`, `src/hpc-cli/pom.xml` | every `gov.nih.nci.hpc` / `hpc*` parent, dependency and project `<version>` |
| `src/hpc-web/pom.xml` | its own `<version>` **and** `<api.version>` (the DME server/API version) |
| `src/hpc-cli/.../commands/HpcBannerProvider.java` | `getVersion()` return value |
| `utils/version` | `hpc.jar.version=hpc-cli-X.Y.Z.jar` |
| `utils/hpc-client/` | `hpc-cli-X.Y.Z.jar` and `lib/hpc-{common,domain-types,dto}-X.Y.Z.jar`; old-version jars removed |

Not versioned with the release: `src/hpc-test` (cuketests) and `src/archives-cleaner`.

## Procedure

Run from the repo root.

### 1. Plan (read-only) and get approval

Run:

```
python3 SKILL_DIR/scripts/plan_release.py --type <major|minor> [--base <ref>]
# or: --version X.Y.Z
# bump-only: --type <major|minor> --base HEAD    jar-only: --version <current> --base HEAD
```

It fetches origin and reports the base commit, base version, computed version, whether the branch already exists (with the next free version), recent release branches, current branch, working-tree state, JDK, the current value of every versioned field at the base, and the jars to be replaced.

Present to the user, in one message:

1. **Release facts**: base ref + commit, base version → new version (bump type), new branch name.
2. **Current field values at base**, highlighting any that are out of sync with the base version (e.g. hpc-web or banner lagging behind); they will all become X.Y.Z.
3. **Jars** that will be replaced.
4. **Blockers/warnings**: branch already exists (offer the suggested next free version), dirty tree (including untracked, non-ignored files) or merge in progress, JDK ≠ 21.
5. **The plan**: the numbered steps 2–6 below with concrete names (branch, version, files).

Then ask for approval with `ask_user` (e.g. choices: "Proceed", "Use suggested version <next>" when there is a conflict, "Change base branch"). Do not modify anything before approval. Resolve blockers first (dirty tree: stop and ask; JDK: ask the user to switch).

### 2. Branch (skip in bump-only mode)

`git switch -c releases/X.Y.Z <base> --no-track`

### 3. Bump versions (skip in jar-only mode)

- `python3 SKILL_DIR/scripts/bump_version.py X.Y.Z`
- The script fails loudly if an expected field is missing. Leave any reported leftovers in unrelated files alone.
- `git diff --stat` must only show POMs, `HpcBannerProvider.java` and `utils/version`, with small line counts (a whole-file diff means CRLF line endings were broken).
- Stage: `git add -- '*pom.xml' src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/commands/HpcBannerProvider.java utils/version`

### 4. Build and refresh jars

`bash SKILL_DIR/scripts/build_and_refresh_jars.sh` (long timeout, ~15 min).

- Offline by default; if Maven fails on missing artifacts, rerun with `--online`.
- Installs the root parent POM, `hpc-server` and `hpc-cli` (whose install phase copies jars into `utils/hpc-client`), packages `hpc-web`, removes jars no longer produced (old `hpc-*` versions, superseded third-party jars), verifies the CLI manifest classpath and stages `utils/hpc-client` and `utils/version`.
- This installs X.Y.Z artifacts into `~/.m2`.

### 5. Verify

- Artifacts exist: `hpc-server-X.Y.Z.war`, `hpc-scheduler-X.Y.Z.war`, `hpc-cli-X.Y.Z.jar`, `hpc-web-X.Y.Z.war`.
- `unzip -l src/hpc-web/target/hpc-web-X.Y.Z.war | grep -o 'hpc-[a-z-]*-[0-9.]*\.jar' | sort -u` shows only X.Y.Z HPC jars.
- `git status --porcelain` shows nothing unstaged and no untracked files other than Maven `target/` output (never stage it).

### 6. Approval, then commit + push

Present a completion summary: branch, version, build artifacts, staged changes (`git diff --cached --stat`, jar renames from `git diff --cached --name-status -- utils`), and anything notable (e.g. fields that were out of sync, removed third-party jars).

Ask for approval with `ask_user` (choices: "Commit and push", "Don't commit yet"). **Do not commit before approval.** Once approved, do both:

- Commit: message `Created branch releases/X.Y.Z.` (bump-only on an existing branch: `Bump version to X.Y.Z.`; jar-only: `Refresh CLI jars for X.Y.Z.`) with the trailer `Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>`.
- Push: `git push -u origin releases/X.Y.Z` (bump-only and jar-only: `git push`). Never force-push.

Report the commit SHA and pushed branch.

## Optional follow-ups (offer, don't do automatically)

- Trigger the DEV build in Jenkins: job `_dme/_lower/DEV/dme-api-dev-manual-build` with `BRANCH=origin/releases/X.Y.Z`.
- Merging a release forward (e.g. `master` into a newer `releases/*`): for version conflicts keep the target branch's versions; for `utils/hpc-client` keep the target branch's jars and remove the other version's; resolve conflicts hunk by hunk so the merged-in side's non-conflicting changes are kept, and preserve CRLF in POMs.
