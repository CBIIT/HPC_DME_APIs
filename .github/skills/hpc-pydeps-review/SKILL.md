---
name: hpc-pydeps-review
description: 'Review and test an HPC DME (CBIIT/HPC_DME_APIs) pull request that updates Python libraries (e.g. Dependabot pip bumps of requirements.txt). Finds open Python-dependency PRs and confirms which to process (asks for a PR number if none found), checks out the branch, installs the new requirements in a throwaway venv, runs pip check / import / TLS CA-bundle checks, updates the script''s local .venv, runs the script end to end, and approves the PR with a short standard comment on success. On failure it reports and asks before posting any change-request review. Use when the user asks to review/test/approve a Python dependency, pip, requirements.txt, or Dependabot Python PR.'
---

# HPC DME Python dependency PR review & test

Review and test a PR that changes Python dependencies, then approve it if every check passes. Run commands from the repo root (`git rev-parse --show-toplevel`). Use the `gh` CLI for GitHub work; the user must be authenticated and have review rights on `CBIIT/HPC_DME_APIs`.

## Hard rules

- **Never merge** the PR, and never push to the PR branch.
- **Never post a negative review on your own.** If anything fails, show the user the results and a draft, then ask before posting a `--request-changes` review or a comment.
- **Never print secrets.** The script's env file (`.dme_access_time.env`, git-ignored) and any personal wrapper alias contain Trino and S3 credentials. Don't `cat`, `source`-and-echo, or print them, and don't include them in output, review text, or memory. Only check that the file exists (`test -f`).
- A real end-to-end run **modifies S3 object tags** in the configured environment. It runs only after the user confirms in step 2. A dry run (`--dry-run`) changes nothing.
- Never delete or recreate the user's `.venv`. Update it in place with `pip install -r`.
- Before checking out the PR, require a clean working tree (`git status --short` empty). Otherwise stop and ask.

## Project map

Python projects in the repo, and the command that runs each one end to end (from the project dir):

| requirements.txt dir | Script | E2E command | Config | Success marker |
|---|---|---|---|---|
| `src/hpc-server/hpc-dao-impl/src/main/scripts/misc/HPCDATAMGM-2088` | `dme_access_time.py` | `./dme_access_time.sh` (add `--dry-run` for a dry run) | `.dme_access_time.env` in the project dir, or the path in `DME_ENV_FILE` (created from `dme_access_time.env.example`) | Real run: line starting `SUCCESS:` and exit 0. Dry run: exit 0 and `DRYRUN` lines. |

- If the env file is missing, offer only the "skip the E2E script run" path, and tell the user how to create it (`cp dme_access_time.env.example .dme_access_time.env && chmod 600 .dme_access_time.env`).
- If the user names their own wrapper command or alias instead, use it, but never print its definition. Run aliases with `bash -c 'shopt -s expand_aliases; source <their rc file> >/dev/null 2>&1` followed by the alias on a **new line**, because bash expands aliases only on lines parsed after they are defined.
- If a PR touches a `requirements*.txt` / `pyproject.toml` that isn't in this table, run the generic checks (step 4). Then ask the user which command, if any, to run end to end.
- Always test the manifest files the PR actually changed (see step 4), not just `requirements.txt`.
- Endpoints used by `dme_access_time.py` (also listed in `dme_access_time.env.example`):
  - Trino: `ncivs-t001-trino-lab.nci.nih.gov:8443`. TLS should verify; health URL `https://ncivs-t001-trino-lab.nci.nih.gov:8443/v1/info` returns 200.
  - VAST S3: `main.sg-ncivs-t001.nci.nih.gov:443`. **Known pre-existing issue:** the server doesn't send the DigiCert Global G2 TLS RSA SHA256 2020 CA1 intermediate, so verification fails with any certifi version, and E2E runs need `DME_INSECURE="true"` (or `--insecure`). Don't count this as a regression.
  - Read the actual hosts from the env file's `DME_TRINO_HOST` / `DME_S3_ENDPOINT` with `grep -E '^export DME_(TRINO_HOST|TRINO_PORT|S3_ENDPOINT)='`, and print only those lines.
- Both hosts need the NIH VPN. If `dig +short <host>` returns nothing, ask the user to connect to the VPN and wait.

## Workflow

### 1. Find the PR

If the user gave a PR number, use it. Otherwise list candidates:

```bash
gh pr list --state open --limit 50 --json number,title,author,headRefName,files,reviewDecision \
  --jq '.[] | select((.headRefName|startswith("dependabot/pip/")) or ([.files[].path] | any(test("(^|/)(requirements[^/]*\\.txt|pyproject\\.toml|Pipfile(\\.lock)?)$")))) | "\(.number)\t\(.reviewDecision // "NONE")\t\(.author.login)\t\(.title)"'
```

- **Candidates found:** use `ask_user` with one choice per PR (`#N – title`). Mark already-`APPROVED` PRs with "(already approved)", and recommend the oldest PR that isn't approved yet. Always add a last choice, `No review – end`. If the user picks it, reply in one line that nothing was reviewed and stop the skill. The user can also type a different PR number.
- **None found:** use `ask_user` (freeform) to ask for the PR number.
- Check the chosen PR with `gh pr view N --json number,title,state,headRefName,baseRefName,author,files,additions,deletions`. If it's not OPEN or changes no Python manifest, tell the user and stop.
- **Already reviewed by the user?** Get your latest review on the PR:

  ```bash
  ME=$(gh api user --jq .login)
  gh pr view N --json reviews,headRefOid --jq '.headRefOid as $h | [.reviews[] | select(.author.login=="'"$ME"'")] | last | {state, submittedAt, commit: .commit.oid, head: $h}'
  ```

  If `state` is not null (any review state), use `ask_user` before going further. Show the state, the date, and whether the PR changed since that review (`commit == head` means unchanged; otherwise new commits, e.g. a Dependabot rebase). Choices:
  - `Yes, run a fresh review` (recommend this if the PR changed since the review).
  - `No, pick a different PR`: go back to the candidate list.
  - `No, stop` (recommend this if the PR is unchanged).

  If the user chooses a fresh review, continue as normal. Posting a new review leaves the earlier one in place.

### 2. Show the plan and confirm

Parse the diff (`gh pr diff N`) into a list of `package: old → new`. Use `ask_user` to confirm the plan:

- Check out branch `<headRefName>`. Note the current branch so you can report it at the end.
- Run the generic checks in a throwaway venv.
- Update `<dir>/.venv` in place, then run the E2E command.
- On success, approve the PR with the standard comment.

Choices: `Proceed with a dry-run E2E (Recommended)`, `Proceed with a real E2E run (modifies S3 tags)`, `Proceed but skip the E2E script run`, `Cancel`.

### 3. Check out

```bash
git status --short            # must be empty
git rev-parse --abbrev-ref HEAD   # remember as ORIG_BRANCH
gh pr checkout N
```

### 4. Generic checks (throwaway venv)

Run in the project dir, using `T=$(mktemp -d)`.

Install what the PR changed (from `gh pr view N --json files`). Never treat an unchanged
`requirements.txt` as coverage for a different file:

| Changed file | Install command |
|---|---|
| `requirements.txt` or another `requirements*.txt` (e.g. `requirements-dev.txt`) | `$T/v/bin/pip install -q -r <file>`, for each changed file. Install `requirements.txt` first if the changed file doesn't include it with `-r`. |
| `pyproject.toml` | `$T/v/bin/pip install -q <project dir>` (add the extras the PR changed, e.g. `"<dir>[dev]"`) |
| `Pipfile` / `Pipfile.lock` | Not supported here. Tell the user, mark the check FAIL ("manifest not tested"), and don't approve. |

1. `python3 -m venv $T/v` and the install command(s) above must succeed.
2. `$T/v/bin/pip check` must print `No broken requirements found.`
3. Import smoke test: import each top-level module the script imports (`grep -nE "^(import|from)" <script>`), and run `ast.parse` on the script.
4. `$T/v/bin/python <script> --help` must exit 0.
5. **If `certifi` changed:**
   - Download the old version: `$T/v/bin/pip download -q --no-deps certifi==<old> -d $T/old && (cd $T/old && unzip -oq certifi-*.whl)`.
   - Diff the root labels: `grep -h "^# Label:" <pem> | sort` for old vs new. Report how many were removed and added, and name any removed DigiCert, Entrust, or Let's Encrypt (ISRG) roots.
   - For each endpoint in the project map, run `openssl s_client -connect host:port -servername host -CAfile <pem>` with both the old and new bundles, and compare the `Verify return code`. **Regression** = `0 (ok)` with old but not with new. Use `-showcerts` to show the issuer chain.
   - Run Python `requests.get(...)` against the Trino health URL using the new venv. It must return 200.
6. If `requests`, `urllib3`, `boto3`, `botocore`, or `trino` changed, still run the Trino health request from 5.
7. `rm -rf $T` when done.

Record each check as PASS or FAIL with a one-line reason.

### 5. Update the user's venv and run the E2E script

Skip this step if the user chose "skip the E2E script run".

```bash
cd <dir>
.venv/bin/pip freeze > "$SESSION_FILES/pre-update-freeze-<N>.txt"   # backup for rollback
.venv/bin/pip install -q -r requirements.txt   # then the same changed-manifest installs as step 4
.venv/bin/pip check
```

`$SESSION_FILES` is the session `files/` directory. If `.venv` doesn't exist, ask before running `./setup_venv.sh`.

Run the E2E command from the project dir (drop `--dry-run` only if the user chose a real run):

```bash
cd <dir>
set -o pipefail
./dme_access_time.sh --dry-run 2>&1 | grep -viE "secret|password|access.?key" | tail -60
```

Use `initial_wait` ≥ 300. PASS = exit 0, the success marker for the run type is present, and no `Traceback`.

### 6a. All checks passed: approve

Post the approval in exactly this format. List one bullet per bumped package in the first item, or combine them inline if there are several:

```bash
gh pr review N --approve --body "$(cat <<'EOF'
Tested locally, approving.

- Installed `<changed manifest(s)>` with the updated `<pkg>` (<old> → <new>): installs cleanly, `pip check` reports no broken requirements.
- Ran `<script>` end-to-end with the updated libraries: completed cleanly with `SUCCESS`.
EOF
)"
```

- If the E2E run was skipped, replace the second bullet with `- Import and \`--help\` smoke tests pass with the updated libraries.` For a dry run, end the second bullet with `completed cleanly (dry run).` instead of `with \`SUCCESS\``.
- Leave out endpoint, TLS, and CA-bundle details and anything environment-specific. Keep those for the chat summary only.
- Verify the result: `gh pr view N --json reviewDecision --jq .reviewDecision` should return `APPROVED`.

### 6b. Any check failed: ask first

- Show a table of every check (PASS/FAIL plus the reason) and the relevant error excerpt, with secrets redacted.
- Offer to roll back the venv: `.venv/bin/pip install -q -r "$SESSION_FILES/pre-update-freeze-<N>.txt"`.
- Draft a short change-request body describing the failure, and ask with `ask_user`. Choices: `Post request-changes review with this text`, `Post as a plain comment instead`, `Don't post anything`. Post only what the user picks.

### 7. Wrap up

Reply in under 100 words: the PR, PASS/FAIL per check, the review posted (or not), and which branch is checked out (`ORIG_BRANCH` was `<x>`). Don't merge, and don't switch branches unless the user asks.
