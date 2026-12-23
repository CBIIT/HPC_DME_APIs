# HPC-DME secrets rollout tools

Operator tools for moving HPC-DME credentials and keys into AWS Secrets Manager. Secrets are named
`<prefix>/<SYSTEM>` (e.g. `DEV/TRINO`), where the prefix is the
`hpc.integration.secrets.environmentPrefix` property. Each holds a JSON object with exactly the
system's fields as non-blank strings, which is the format the server checks at startup. The tools
reject any other field set:

| System | `--fields` |
|---|---|
| `TRINO`, `AWS`, `LDAP` | `username,password` |
| `ORACLE` | `username,password,key` |
| `JWT` | `key` |

Every environment that uses the same prefix shares the secrets.

Requirements: Python 3.6+ (standard library only), and AWS CLI v2 (v1 doesn't report service errors
with their own exit status) with an identity that can read the secrets and, to create them,
`secretsmanager:CreateSecret`. Run the tools from an interactive terminal: they stop if the input
echo can't be turned off. Provisioning handles SIGHUP/SIGTERM as cancellation so temporary secret
files are removed before exit. The tools never print a value, put one on a command line or show AWS CLI
output (it may contain credentials, e.g. from a `credential_process` helper). An AWS CLI failure is
reported by its AWS error code only when the CLI exits with the service-error status (254), its
whole error output is that operation's error line, and the code is a known AWS error code; any
other failure is reported as an unrecognized AWS CLI error, and the tools stop. Only that
recognized `ResourceNotFoundException` counts as "not found".

## `hpc_secret_provision.py` — create or verify a secret

```bash
utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/TRINO --fields username,password
```

- It first reads the secret. If the read fails for any reason other than "not found" (for example
  access denied), it stops before asking for any value.
- It checks that `--fields` is exactly the system's field set before any AWS call.
- It asks for each value twice without echo. The two entries must match, and a value must not be
  blank or the `< Configure Me >` placeholder.
- If the secret doesn't exist, it creates it from a file in a new owner-only temporary directory,
  deletes the file, and reads the secret back to verify it: `CREATED <name> (version <id>)`.
- Oracle keys must have an AES-supported length (16, 24 or 32 bytes); JWT keys must be valid
  Base64 encoding of at least 256 bits, as the application requires.
- If the secret exists, it never changes it. Read again after the values are entered (it may have
  been rotated meanwhile), the secret must be valid and hold exactly the values entered: `EXISTS <name> (version <id>)`. Otherwise it stops, because another environment with the
  same prefix may use it.
- If a newly created secret fails read-back verification, the error reports its ARN, version and a
  protected receipt path. The receipt is written only after a successful `CreateSecret` response,
  under an owner-only directory in the operator's home. Repair requires both
  `--repair-version <id>` and `--repair-receipt "<path>"`; it verifies the receipt's secret name,
  region, ARN and version against the current secret before and after prompting. A missing,
  insecure, mismatched or stale receipt is refused. It reads corrected values without echo and writes
  a uniquely labeled version through a temporary owner-only file, without using the rotation
  workflow's `AWSPENDING` label. It promotes that version to `AWSCURRENT` only by moving the stage
  from the exact version just verified, so a concurrent rotation makes promotion fail instead of
  being overwritten. It verifies the promoted version by reading it back, removes the temporary
  label and receipt after success, and reports if label cleanup needs operator attention. It never repairs a secret that existed
  before the failed create. The operator must obtain temporary `secretsmanager:PutSecretValue` and
  `secretsmanager:UpdateSecretVersionStage` permissions scoped to that secret's ARN, then remove
  them after repair. Do not use this recovery path for a pre-existing secret with different values.
- Exit status: 0 when the secret holds the values entered, 1 on any failure (`STOPPED: <reason>`;
  don't deploy), 2 on invalid arguments, including a `--name` or `--fields` value that isn't valid
  for the system (no AWS call is made). It is safe to rerun.

## `hpc_secrets_preflight.py` — check a host before moving its values to the secrets store

Run it on each Tomcat host as the Tomcat user (real and effective uid; it reads
`/proc/<pid>/environ`), with the deployed properties file of each app on the host and the rollout
key file:

```bash
utils/secrets-rollout/hpc_secrets_preflight.py --catalina-base <catalina.base> --prefix DEV --region us-east-1 \
  --api-properties <api>/WEB-INF/spring/hpc-server.properties \
  --scheduler-properties <scheduler>/WEB-INF/spring/hpc-scheduler.properties \
  --migration-properties <migration>/WEB-INF/spring/hpc-scheduler-migration.properties \
  --rollout-key-file ~/hpc-rollout.key
```

- Pass the three distinct, deployed properties files under their named options. The API file must
  be named `hpc-server.properties`, the scheduler file `hpc-scheduler.properties`, and the
  scheduler-migration file `hpc-scheduler-migration.properties`; repeated or hard-linked files are
  rejected.
- It finds the Tomcat started with `-Dcatalina.base=<catalina.base>` (or use `--pid`, which must be
  a process started with that `catalina.base`). It stops if
  any checked key is set as a JVM system property (on the command line, in `JAVA_TOOL_OPTIONS`,
  `JDK_JAVA_OPTIONS` or `_JAVA_OPTIONS`, or in `conf/catalina.properties`) or as an environment
  variable (any case, `_` for `.`), because that would override the files. It prints only names.
  It stops if it can't check everything (an options file, `-Dcatalina.config`, an unreadable
  process); that message names only the source, never the option text. It reads the JVM options
  variables as the JVM does (quotes group an option and are removed) and takes a property name only
  from an option that starts with `-D`, up to the first `=`, so a `-D` inside a value is never
  reported; an unmatched quote stops.
- It runs the AWS CLI (found on the tool's `PATH`) with Tomcat's exact environment and working
  directory, read from `/proc/<pid>/environ` and `/proc/<pid>/cwd` and never printed, so `HOME`, the
  `AWS_*` variables and anything a
  `credential_process` uses (e.g. `PATH`) are Tomcat's. Before it reads the rollout key or a
  secret, it prints the real and effective uids of the tool and of Tomcat and stops if they differ
  (the passwd home directory used when `HOME` is unset, file permissions and the instance profile
  then match too), or if Tomcat sets an `aws.*` or `user.home` JVM system property (any source
  above), which the CLI can't reproduce.
- It reads each app's properties the way Spring does: the bundled file, then the host's
  `conf/hpc-server/hpc-server.properties`, which wins even with an empty value. It parses them as
  `java.util.Properties` does (escapes, continued lines, ISO-8859-1, a `\uD83D\uDD12` surrogate
  pair is one character). A missing or malformed file
  stops the check.
- It checks that every app uses the given prefix and region. An app is on the new release when its
  bundled file has `hpc.integration.secrets.region`. On the previous release,
  `hpc.service.systemAccount.aws.region` must hold the region, and so must
  `hpc.integration.secrets.region` once the external file sets it. With `--require-region-key`,
  the external file must already set `hpc.integration.secrets.region` (use it after adding the key,
  quickstart § 4).
- It reads the rollout key (at least 32 characters, one line) from `--rollout-key-file`, which must
  be a regular file (not a symbolic link) owned by the tool's user with no group or other
  permissions, or asks for it without echo when the option is omitted. Generate a new key for each
  rollout into an owner-only file without printing it, e.g.
  `(umask 077 && set -o noclobber && openssl rand -hex 32 > ~/hpc-rollout.key)`. This fails rather
  than overwriting an existing path; choose a new path if the file already exists. Copy that file
  over a secure channel (e.g. `scp`) to the Tomcat user of each host, keeping mode 0600. Use the
  same key on every host so the digests can be compared, and delete the files after the rollout.
- For each value that moves to a secret, it prints a keyed digest (HMAC-SHA256, first 16 hex digits)
  per previous-release app and for the existing secret (with its version ID), or `none` when the
  secret doesn't exist yet. It stops on a value that is missing, empty, blank, `< Configure Me >` or
  a `${...}` reference, on any digest that differs, on a secret that can't be read or is invalid,
  and on a missing secret when an app on the new release needs it.
- Exit status: 0 and `PASS`, or 1 and `STOP: <reasons>` (don't provision or deploy); 2 on invalid
  arguments, including a `--prefix` that isn't a valid secret name part. It changes nothing.

## `hpc_secrets_cleanup.py` — back up and check the external file at the gated cleanup

Run it as the owner of `<catalina.base>/conf/hpc-server/hpc-server.properties`, only once every app
that uses the file runs the release that reads the secrets and a rollback is no longer planned:

```bash
utils/secrets-rollout/hpc_secrets_cleanup.py backup --catalina-base <catalina.base> --backup-dir ~/hpc-secrets-backup
# Remove the 6 moved keys and hpc.service.systemAccount.aws.region from the file, then:
utils/secrets-rollout/hpc_secrets_cleanup.py check --catalina-base <catalina.base> --prefix <prefix> --region <region>
```

- `backup` creates the directory with mode 0700, or checks that an existing one is a real directory
  (not a link) owned by you with no group or other access. It writes a new file (never replaces
  one) with mode 0600, whatever the source's mode and the umask, and verifies its content and mode.
- `check` parses the file as `java.util.Properties` does, so a key written with escapes or continued
  lines is found, and stops if it still sets `hpc.dao.oracle.username`, `hpc.dao.oracle.password`,
  `hpc.dao.oracle.encryptor.key`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password`,
  `hpc.service.security.authenticationTokenSignatureKey` or `hpc.service.systemAccount.aws.region`.
  It also requires the external file to set the exact expected `hpc.integration.secrets.environmentPrefix`
  and `hpc.integration.secrets.region`. It prints key names only.
- Exit status: 0 and `PASS`, 1 and `STOP: <reason>`, 2 on invalid arguments.

Until the cleanup, don't rotate the Oracle or LDAP password: apps on the previous release, and a
rollback, still read it from the file. If one must change, update the secret and the property in
every external file that uses the prefix together, and restart all 3 apps on every affected host.
The JWT signing key and the Oracle encryption key never change.

## Tests

```bash
python3 -m unittest discover -s utils/secrets-rollout/tests
```

The tests run the tools against a fake `aws` CLI (`tests/fake_aws.py`) and a fake `/proc` tree, in a
workspace under `utils/secrets-rollout/target/` (not `/tmp`, which CI agents mount `noexec`). They
cover the success and failure paths, and they check that no value appears in the output, in the AWS
CLI arguments or in a leftover file. The properties parser tests also compare each case with
`java.util.Properties` when a JDK 11+ `java` is available (`JAVA_HOME` or the `PATH`).
