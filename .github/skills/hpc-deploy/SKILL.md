---
name: hpc-deploy
description: 'Build and deploy HPC DME (CBIIT/HPC_DME_APIs) code to a lower environment via Jenkins. Default is an API (hpc-server) DEV build deployed to DEV1 from the current branch; offers the user''s open-PR branches and the latest releases/X.Y.Z branch as alternatives, always confirms first, and offers other targets (DEV2, UAT, Web, API+Web, deploy an existing build). Never deploys to PROD. Use when the user asks to build/deploy/push code to dev, dev1, dev2, or uat, or to "deploy my branch".'
---

# HPC DME Jenkins build & deploy

Triggers a Jenkins **build** job for a branch, waits for it, then triggers the matching **deploy** job with that build. After the user confirms the plan, the build and deploy run in a **background agent** so the chat stays free. All Jenkins work goes through the `jenkins-*` MCP tools.

## Prerequisites

- A `jenkins` MCP server configured in the user's Copilot client, pointing at the DME Jenkins with the user's **own** Jenkins credentials or API token. If the `jenkins-*` tools are missing, stop and tell the user to configure it. Never ask for credentials in chat.
- NIH VPN. If Jenkins calls fail with connection or DNS errors, ask the user to connect and retry.
- `gh` CLI authenticated to GitHub (used to list the user's open PRs).

## Hard rules

- **Never touch PROD** (`_dme/_upper/*`). If the user asks for PROD, refuse and tell them to use Jenkins directly.
- **Always confirm before triggering anything** (step 3). Do not skip this, even when the user says "deploy to dev1".
- Only trigger jobs from the table below. Do not use the `scheduled`, `auto-release`, or `tracy_test_not_used` jobs.
- Deploys stop and restart Tomcat on the target host. API and Web for the same environment share a host and Tomcat, so **never run two deploys to the same host concurrently**.

## Job map

| Target | Component | Build job (param = `origin/<branch>`) | Deploy job (param = build displayName) | Host |
|---|---|---|---|---|
| DEV1 | API | `_dme/_lower/DEV/dme-api-dev-manual-build` (`BRANCH`) | `_dme/_lower/DEV/dme-api-dev1-manual-deploy` (`BRANCH`) | fsdsgl-dmeap01d |
| DEV2 | API | `_dme/_lower/DEV/dme-api-dev-manual-build` (`BRANCH`) | `_dme/_lower/DEV/dme-api-dev2-manual-deploy` (`BRANCH`) | fsdsgl-dmeap02d |
| UAT  | API | `_dme/_lower/UAT/dme-api-uat-build` (`BRANCH_OR_TAG`) | `_dme/_lower/UAT/dme-api-uat-deploy` (`BRANCH_OR_TAG`) | fsdsgl-dmeap01t |
| DEV1 | Web | `_dme/_lower/DEV/dme-web-dev-manual-build` (`BRANCH`) | `_dme/_lower/DEV/dme-web-dev1-manual-deploy` (`BRANCH`) | fsdsgl-dmeap01d |
| DEV2 | Web | `_dme/_lower/DEV/dme-web-dev-manual-build` (`BRANCH`) | `_dme/_lower/DEV/dme-web-dev2-manual-deploy` (`BRANCH`) | fsdsgl-dmeap02d |
| UAT  | Web | `_dme/_lower/UAT/dme-web-uat-build` (`BRANCH_OR_TAG`) | `_dme/_lower/UAT/dme-web-uat-deploy` (`BRANCH_OR_TAG`) | fsdsgl-dmeap01t |

- DEV1 and DEV2 share one DEV build job per component. A DEV build can go to either environment, but a UAT deploy only accepts UAT builds.
- Build param value: `origin/<branch>`, e.g. `origin/features/HPCDATAMGM-2244`.
- Deploy param value: the build's **displayName**, formatted `<buildNumber>::origin/<branch>`, e.g. `856::origin/releases/3.31.0`. The deploy job's choice list contains only **successful** builds of its build job.
- Typical durations: build is about 60-75s; deploy is about 15-30s.

## Workflow

### 1. Choose the branch

If the user named a branch in the request, use it and skip the question. Otherwise, gather candidates from the repo root:

- **Current branch** (default): `git rev-parse --abbrev-ref HEAD`.
- **Branches with the user's open PRs**:
  `gh pr list --author @me --state open --json number,headRefName,baseRefName,title,isCrossRepository --jq '.[] | select(.isCrossRepository|not) | "\(.headRefName)\t#\(.number) → \(.baseRefName): \(.title)"'`
- **Latest release branch**:
  `git ls-remote --heads origin 'releases/*' | sed 's#.*refs/heads/##' | grep -E '^releases/[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -1`

Ask with `ask_user` using one question, e.g. "Which branch should I build?". List the choices in this order, without duplicates. If a branch appears more than once, keep the first entry and add the other labels to it.
1. `<current branch> (current, default)`
2. One entry per open PR: `<headRefName> — PR #N: <title, truncated to ~60 chars>`
3. `<latest releases/X.Y.Z> (latest release)`

The freeform answer lets the user type any other branch.

Then validate the chosen branch:

- Run `git fetch origin <branch> --quiet` and check that `origin/<branch>` exists (`git ls-remote --heads origin <branch>`). If it doesn't exist, stop and tell the user to push it first.
- Jenkins builds **origin**, not local. If the chosen branch is the current branch and local `HEAD` != `origin/<branch>` (`git rev-list --left-right --count origin/<branch>...HEAD`), warn the user. Report unpushed commits and uncommitted changes (`git status --porcelain`). Do **not** push on their behalf without explicit approval.

### 2. Pre-flight check

- Call `jenkins-get_running_builds` and `jenkins-get_all_queue_items`. If a selected build or deploy job, or another deploy to the same host, is already running or queued, tell the user, since it may affect their choice.

### 3. Confirm (required)

Use `ask_user` with one question. Put the default first. Example:

> Ready to build `origin/<branch>` (HEAD `<short-sha>`) and deploy. Pick a target:

Choices, in this order:
1. `API → DEV1 (default)`
2. `API → DEV2`
3. `API → UAT`
4. `Web → DEV1`
5. `Web → DEV2`
6. `Web → UAT`
7. `API + Web → DEV1`
8. `Deploy an existing successful build (skip build)`
9. `Cancel`

The user can also type freeform text, such as a different branch, "API+Web → UAT", or "build only". Interpret it, restate the final plan in one line, and ask once more if it is ambiguous. If they picked option 8, list the last 5 successful builds' display names for the relevant build job and let them choose. You can use the read-only groovy snippet below.

### 3b. Hand off to the background (default)

Steps 1–3 are interactive and stay in the main chat. Once the plan is confirmed, **run steps 4–7 in a background agent** so the chat stays free:

- Call the `task` tool with `agent_type: "task"`, `mode: "background"`, `name: "hpc-deploy-<env>"`, and the prompt template below with every value filled in. The background agent cannot ask the user anything, so resolve every decision before handing off.
- Tell the user in one line, e.g. "Building `origin/<branch>` → API DEV1 in the background (agent `hpc-deploy-dev1`). I'll report when done.", then end the turn or carry on with whatever the user asks next. **Do not poll** `read_agent`.
- When the completion notification arrives, call `read_agent` once and give the user the step 7 summary. If it failed, include the failure excerpt.
- On macOS, the background agent also sends a **desktop notification** (`osascript`, title "HPC Deploy") with the outcome, so the user hears about it even when away from the terminal. In foreground mode, send the same notification at the end of step 7. On other platforms, skip the notification.
- Run in the foreground (steps 4–7 inline) only if the user asks to wait or watch.

Background prompt template:

```
Run an already-approved HPC DME Jenkins build+deploy. Do not ask questions; do not trigger anything not listed here; never touch _dme/_upper/* (PROD).
Plan (in order):
<for each component>
- BUILD  job=<build job>  data={"<PARAM>": "origin/<branch>"}
- DEPLOY job=<deploy job> data={"<PARAM>": "<displayName of that build>"}   # or a fixed displayName if skipping the build
</for>
Rules:
1. Trigger with jenkins-build_item (build_type=buildWithParameters) and keep the returned queue id. Resolve the build number only from that queue id: poll jenkins-get_queue_item(<id>) until executable.number is set; if the queue item has expired, find it with read-only jenkins-run_groovy_script:
   def b = jenkins.model.Jenkins.instance.getItemByFullName("<job>").getBuilds().find { it.queueId == <queue id> }; println(b ? b.number + " | " + b.displayName : "NOT FOUND")
   Never pick a build by "newest build" or branch name; a shared job may run other users' requests. If no queue id was returned or the build cannot be resolved, stop and report it without deploying.
2. Poll jenkins-get_build every 20s (bash `sleep 20`) until building=false. Typical: build 60-75s, deploy 15-30s. Give up after 15 min and report it as stuck.
3. If a build is not SUCCESS: do NOT deploy. Collect jenkins-get_build_test_failures and jenkins-get_build_console_output(pattern="ERROR|FAIL|BUILD", last ~40 lines) and stop.
4. Deploy value = the build's displayName, read via read-only jenkins-run_groovy_script:
   def b = jenkins.model.Jenkins.instance.getItemByFullName("<build job>").getBuildByNumber(<N>); println b.displayName + " | " + b.result
   It must be "<N>::origin/<branch>".
5. Builds for different components may run in parallel; deploys to the same host must run sequentially (API first, then Web).
6. Use jenkins-run_groovy_script only for read-only snippets.
7. When finished (success, failure, or stuck), if `uname` is Darwin, send a macOS desktop notification as the very last action (even on failure); skip it on other platforms:
   osascript -e 'display notification "<ENV> <COMPONENT(S)>: <SUCCESS|FAILED|STUCK> — <job> #<N>" with title "HPC Deploy" subtitle "origin/<branch>" sound name "<Glass on success, Basso on failure/stuck>"'
   Keep the message under ~100 chars and do not put double quotes inside it.
Final answer: for each job, give the job, number, result and URL. Also give the deploy value used, the target host, and any failure excerpt.
```

### 4. Build

For each component in the plan:

1. Call `jenkins-build_item` with `fullname` = build job, `build_type` = `buildWithParameters`, and `data` = `{"<PARAM>": "origin/<branch>"}`.
2. Resolve the build number from the queue id returned by `jenkins-build_item`. Poll `jenkins-get_queue_item` until it has `executable.number`. Jenkins drops queue items a few minutes after they start. If the item is gone, find the build by its queue id with this read-only `jenkins-run_groovy_script`:

   ```groovy
   def b = jenkins.model.Jenkins.instance.getItemByFullName("<build job>").getBuilds().find { it.queueId == <queue id> }
   println(b ? b.number + " | " + b.displayName : "NOT FOUND")
   ```

   Never use "the newest build" or a branch-name match as a fallback, because other users' requests may run on the same job. If no queue id was returned or the build cannot be resolved, stop and tell the user. **Do not deploy.**
3. Poll `jenkins-get_build` (`bash sleep 20` between polls) until `building == false`. Report progress briefly.
4. If `result != SUCCESS`, stop. Show `jenkins-get_build_test_failures` if any, plus the tail of `jenkins-get_build_console_output` using a pattern such as `ERROR|FAIL|BUILD`. **Do not deploy.**

When there are both API and Web builds, you can trigger the two builds in parallel because they use different jobs.

### 5. Get the deploy value

Read the build's displayName with this read-only `jenkins-run_groovy_script`:

```groovy
def b = jenkins.model.Jenkins.instance.getItemByFullName("<build job>").getBuildByNumber(<N>)
println b.displayName + " | " + b.result
```

It should be `<N>::origin/<branch>`. Use it as-is for the deploy param.

### 6. Deploy

1. Call `jenkins-build_item` with the deploy job, `buildWithParameters`, and `{"<PARAM>": "<displayName>"}`.
2. Resolve and poll as in step 4.
3. When deploying API and Web to the same environment, run the deploys **sequentially**: API first, then Web.
4. If a deploy fails, show the console tail and stop.

### 7. Report

Give a short summary: branch and SHA, build `#N` with its URL and result, deploy `#M` with its URL and result, and target host. Remind the user that the API needs a minute or two after Tomcat restarts.

## Read-only helper: list recent successful builds

```groovy
import hudson.model.Result
def j = jenkins.model.Jenkins.instance.getItemByFullName("<build job>")
j.getBuilds().overThresholdOnly(Result.SUCCESS).limit(5).each { println it.displayName }
```

Use `jenkins-run_groovy_script` **only** for read-only snippets like these. Never use it to trigger, modify, or delete anything.
