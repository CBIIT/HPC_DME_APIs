---
applyTo: "specs/**,.specify/bugs/**"
---

# Spec Kit feature artifacts (specs/HPCDATAMGM-<id>/, .specify/bugs/)

These rules apply when writing or reviewing `spec.md`, `plan.md`, `research.md`, `data-model.md`,
`contracts/`, `quickstart.md` and `tasks.md`. The constitution (`.specify/memory/constitution.md`)
governs; the items below are the issues PR review raises most often.

## Design completeness

- Describe the transition as well as the target state (Principle VIII): the releases and
  environments that run side by side (DEV1/DEV2, API and scheduler WARs, hosts not yet upgraded),
  resources shared between environments (secret prefixes, `HPC_SYSTEM_ACCOUNT` rows, accounts),
  what the previous release needs for rollback and how long it is kept, credential/key rotation
  during that window (including in-flight transfers, presigned URLs and tokens), and cleanup steps
  gated on "all consumers migrated and rollback window closed".
- Each WAR has its own Spring context: say how the API, scheduler and scheduler-migration WARs each
  pick up a change (restart or their own reload) and what happens in between.
- For any runtime reload or pool/client swap, the plan's Failure Handling table states validation
  before publish, behavior on failure (previous state kept, DB writes undone), the unchanged case,
  concurrency and resource cleanup; each row has a test task.
- For secrets: list every path where secret text could leave the process (logs, exception
  messages and causes, REST errors, operator commands and output) and how it is prevented.
- State error behavior precisely and consistently (e.g. "throws `HpcException` `UNEXPECTED_ERROR`",
  not "returns null") and keep FRs, edge cases and research decisions in agreement.

## Operator procedures (quickstart.md, runbooks)

- Keep Markdown procedures to short command lists. Logic with loops, parsing or comparisons
  belongs in version-controlled, tested code (a script with a test harness, a small Java tool, or
  an application startup self-check) that the quickstart calls.
- Commands that remain must:
  - stop at the first failure and print a clear `STOPPED`/`FAILED` result; print `DONE` only when
    every step succeeded;
  - treat only an explicit not-found error (e.g. `ResourceNotFoundException`) as "absent"; any other
    error (access denied, throttling, network) stops the procedure;
  - use only API actions the documented IAM policy grants (e.g. `GetSecretValue` vs `DescribeSecret`)
    and the documented HTTP verb of each endpoint;
  - be safe to re-run: never overwrite an existing value silently; report `EXISTS (not changed)`;
  - verify the result after creating or changing something (read it back, check the loaded version);
  - keep secret values out of argv, shell history, files outside a protected location, and output
    (no unsalted hashes);
  - read effective configuration the way the application does: bundled file, external
    `${catalina.base}/conf/hpc-server/hpc-server.properties` (wins even when empty), JVM `-D`
    options (incl. `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`) and same-name environment
    variables; handle CRLF, Java properties escapes, `${...}` placeholders and unreadable files;
  - check every value they depend on (e.g. the secrets prefix and region), not only the value
    being changed, and use exact matches rather than broad `grep` patterns.

## Commands, tasks and evidence

- Run every command once as written before committing it. In `src/hpc-server`, single-module runs
  use `mvn -pl <module> -am package -Dtest=<Test> -Dsurefire.failIfNoSpecifiedTests=false`
  (`test`/`compile` fail on a clean checkout).
- Verification greps in tasks must match only the intended files (exclude tests, `target/` and
  configuration where needed) and be checked against the tree.
- When code changes during implementation or review, update every artifact that describes the
  changed behavior in the same commit, and refresh test counts and validation evidence in the PR
  description.
