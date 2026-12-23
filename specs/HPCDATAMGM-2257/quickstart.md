# Quickstart: Validate HPCDATAMGM-2257

See [plan.md](./plan.md), [contracts/](./contracts/) and [data-model.md](./data-model.md).

## Prerequisites

- JDK 21 and Maven. Python 3.6+ and AWS CLI v2 on the hosts (operators only), with rights to read
  the prefix's secrets and, for § 3, to create them. A failed create read-back may require a
  temporary `secretsmanager:PutSecretValue` and `secretsmanager:UpdateSecretVersionStage` grants
  scoped to that secret's ARN for the guarded repair in § 3; remove them immediately afterward.
- HPCDATAMGM-2256 deployed or in the same release: the hosts' read identity on `<prefix>/*` and
  `hpc.integration.secrets.environmentPrefix` set. Local environments use the DEV secrets (prefix `DEV`).
- Access to the current properties of the 3 apps in the target environment, including each host's
  external `conf/hpc-server/hpc-server.properties`.

## 1. Unit tests

```bash
cd src/hpc-server
mvn -B -pl hpc-common,hpc-integration-impl,hpc-dao-impl,hpc-app-service-impl -am package \
  -Dtest='HpcSqlExceptionDiagnosticsTest,HpcSecretsProxyImplTest,HpcLdapAuthenticationProxyImplTest,HpcOracleConnectionDAOImplTest,HpcTrinoConnectionDAOImplTest,HpcEncryptorTest,HpcOracleDataSourceTest,HpcSecretsLoaderTest,HpcSecurityServiceImplTest,HpcDataManagementConfigurationLocatorTest,HpcSystemAccountLocatorTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -B clean install    # full build
cd ../..
python3 -m unittest discover -s utils/secrets-rollout/tests    # the rollout tools
```

Expected: all pass. The `HpcSecretsProxyImplTest` cases from HPCDATAMGM-2256 (AWS and Trino) pass
unchanged.

The no-leftovers check prints nothing (run it from any directory of the checkout):

```bash
git -C "$(git rev-parse --show-toplevel)" grep -nE 'hpc\.dao\.oracle\.(username|password|encryptor\.key)|hpc\.integration\.ldap\.(username|password)|authenticationTokenSignatureKey|hpc\.service\.systemAccount\.aws\.' -- src/hpc-server
```

## 2. Pre-deployment check (per host, Jira OI 1)

On each host, run [`hpc_secrets_preflight.py`](../../utils/secrets-rollout/README.md) as the Tomcat
user, with the region and prefix the apps will use, the deployed properties file of each app and the
rollout key file (below):

```bash
utils/secrets-rollout/hpc_secrets_preflight.py --catalina-base <catalina.base> --prefix <prefix> --region <region> \
  --api-properties <api>/WEB-INF/spring/hpc-server.properties \
  --scheduler-properties <scheduler>/WEB-INF/spring/hpc-scheduler.properties \
  --migration-properties <migration>/WEB-INF/spring/hpc-scheduler-migration.properties \
  --rollout-key-file ~/hpc-rollout.key
```

Pass the three distinct deployed files, each under its named option; the tool checks the expected
filename and rejects repeated or hard-linked files.

It changes nothing and prints no value. It stops (`STOP: <reasons>`, exit 1) when:

- the running Tomcat sets one of the 6 keys, the secrets prefix or either region key as a JVM system
  property (command line, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`,
  `conf/catalina.properties`) or an environment variable (e.g. `HPC_DAO_ORACLE_PASSWORD`), which
  would override the files; or it can't check that (an options file, an unreadable process);
- the tool may not resolve the same AWS identity as Tomcat's AWS SDK: its real or effective uid
  isn't Tomcat's, or Tomcat sets an `aws.*` or `user.home` system property (set it through Tomcat's
  `AWS_*` variables or `~/.aws` files instead). The tool runs the AWS CLI with Tomcat's exact
  environment and working directory (from `/proc/<pid>/environ` and `/proc/<pid>/cwd`, never
  printed), so relative credential files and anything a `credential_process` uses resolve as
  Tomcat's; run it as the Tomcat user, e.g.
  `sudo -u <tomcat user>`;
- an app doesn't use the prefix and region given. A previous-release app reads the region from
  `hpc.service.systemAccount.aws.region`; once the external file sets
  `hpc.integration.secrets.region` (§ 4), that must match too;
- a value that moves to the secrets store (Oracle username, password and encryption key; LDAP
  username and password; JWT key) is missing, empty, blank, `< Configure Me >` or a `${...}`
  reference in a previous-release app, or differs between the apps or from the existing secret;
- a secret can't be read or is invalid, or doesn't exist while an app on this release needs it.

It reads the files as Spring does (bundled, then the external file, which wins even when empty) and
prints a keyed digest (HMAC-SHA256 with a rollout key, first 16 hex digits) of each value, which
can't be used to test password guesses without the key. Generate a new random key for each rollout
into a new owner-only file without printing it, `(umask 077 && set -o noclobber && openssl rand -hex 32 > ~/hpc-rollout.key)`.
This fails rather than overwriting an existing path; choose a new path if the file already exists.
Copy the key over a secure channel (e.g. `scp`) to the Tomcat user of each host (mode 0600, owned
by that user; the tool stops otherwise), use the same key on every host, and delete the files after
the rollout. Without `--rollout-key-file` the tool asks for the key without echo.

Expected: `PASS`. `none` means the secret doesn't exist yet (§ 3 creates it). The secrets are shared
by every environment with the same prefix (DEV1, DEV2 and local share `DEV`), so run the check on
every host that uses the prefix and compare the digests across the hosts too.

An app already running this release no longer reads the 6 properties: the check only requires its
secrets to exist and be valid. It reads the secrets only at startup, so also check that each of its
apps loaded the current version of each secret: the version ID in the app's last
`Read secret <prefix>/<name> (version <id>)` log line must equal the version the check prints for
that secret. If they differ, stop: the app holds other values than the current secret, and
restarting it would switch its keys. Confirm the two versions hold the same values, or resolve it,
before deploying.

On `STOP`, resolve the cause, or give the environment its own prefix, before provisioning or
deploying. Never overwrite an existing secret to make it match: an environment that shares the
prefix may be using it.

## 3. Provision secrets (DEV)

Create each missing secret with the current values
([contracts/secret-format.md](./contracts/secret-format.md)), using
[`hpc_secret_provision.py`](../../utils/secrets-rollout/README.md). It asks for each value twice
without echo, creates the secret from an owner-only temporary file it deletes, and reads it back. An
existing secret is never changed; it must already hold the values entered.

```bash
utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/ORACLE --fields username,password,key \
  && utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/LDAP --fields username,password \
  && utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/JWT --fields key \
  && echo "DONE: rerun § 2 before deploying" || echo "STOPPED: do not deploy"
```

Each secret prints `CREATED <name> (version <id>): read back and verified` or
`EXISTS <name> (version <id>): holds the values entered, not changed`. On
`STOPPED: <reason>` (e.g. `AccessDeniedException`, or an existing secret that holds other values),
fix the cause and rerun: existing secrets that match are skipped.

`DONE` is not the gate: rerun § 2 on every host that uses the prefix, with the same rollout key. It
must now print a digest for each secret (no `none`) equal to the apps' digest. If a newly created secret fails read-back verification, the tool reports its ARN and version.
After arranging temporary `secretsmanager:PutSecretValue` and `secretsmanager:UpdateSecretVersionStage`
permissions scoped to that ARN, rerun the provision command with
`--repair-version <reported-version> --repair-receipt "<reported-receipt-path>"`
and enter the corrected values. The receipt is written only after this invocation's successful
`CreateSecret` response, under an owner-only directory in the operator's home. Repair requires that
receipt and verifies its secret name, region, ARN and version against the current secret before and
after prompting; it refuses a missing, insecure, mismatched or stale receipt. It writes corrected
values under a unique temporary stage (not the rotation workflow's `AWSPENDING` stage) and promotes
to `AWSCURRENT` only if the stage is still on the exact version checked before writing, so a
concurrent rotation is not overwritten. It verifies the promoted version by reading it back, removes
the temporary stage and receipt after success, and reports if stage cleanup needs operator attention.
Remove the temporary permission
afterward. Never use repair for a secret that existed before the failed create: another environment
with the same prefix may use it, and a different JWT or encryption key would invalidate its tokens
or encrypted data.

## 4. Configure and deploy (DEV1)

The previous release still reads the 6 keys and `hpc.service.systemAccount.aws.region`, so keep
them until no app on any host that uses the external file can run, or be rolled back to, the
previous release ([contracts/properties-changes.md](./contracts/properties-changes.md)). This
release ignores them.

1. In each host's external `conf/hpc-server/hpc-server.properties`, add
   `hpc.integration.secrets.region=<region>` next to `hpc.service.systemAccount.aws.region`, with
   the same value. A missed key doesn't fail startup (the WARs bundle `us-east-1`), so rerun § 2
   with `--require-region-key`, which stops when the external file doesn't set it.
2. Issue a token with the current release (e.g. `GET /authenticate` with LDAP credentials) and save
   it as `OLD_TOKEN`.
3. Deploy the API, the scheduler and scheduler-migration (`/hpc-deploy`), then run § 5.
4. Cleanup, only after all 3 apps on every host that uses the file run this release and a rollback
   is no longer planned. As the owner of the external file:

   ```bash
   utils/secrets-rollout/hpc_secrets_cleanup.py backup --catalina-base <catalina.base> --backup-dir ~/hpc-secrets-backup
   # Remove the 6 keys and hpc.service.systemAccount.aws.region from the external file, then:
   utils/secrets-rollout/hpc_secrets_cleanup.py check --catalina-base <catalina.base> \
     --prefix <prefix> --region <region>
   ```

   `backup` writes a new 0600 copy into an owner-only (0700) directory, whatever the file's own
   mode, and verifies it. `check` parses the file as the app does (escapes and continued lines
   included), requires the exact secrets prefix and region, and must print `PASS`; it prints key
   names only. Restart the apps and check they
   start. Delete the backup once the rollback window has passed.

Until the cleanup, don't rotate the Oracle or LDAP password: the previous release, and a rollback,
read it from the external file. If one must change, update the secret and the property in every
external file that uses the prefix together, then restart all 3 apps on every affected host. Never
change the JWT signing key or the Oracle encryption key.

## 5. Validation scenarios

| # | Scenario | Expected | Covers |
|---|----------|----------|--------|
| 1 | Start all 3 apps | They start. The logs show "Read secret DEV/ORACLE", "DEV/LDAP" and "DEV/JWT" and "Startup secrets applied", with no values | SC-001, AC 1 |
| 2 | Call an authenticated endpoint with `OLD_TOKEN` | Accepted | SC-002, AC 3 |
| 3 | LDAP login (`GET /authenticate`), then use the new token; look up a user (e.g. register a user, which fetches the first and last name from LDAP) | Login, new token and lookup all succeed | SC-001, AC 1 |
| 4 | Use features that read encrypted values written before the deployment (e.g. run a saved named query, a download with stored credentials, scheduler tasks using `HPC_SYSTEM_ACCOUNT` rows), and register a new value that is stored encrypted, then read it back | All succeed. No "Failed to decrypt" in the logs | SC-003, AC 4 |
| 5 | `grep -E` for the 6 removed keys on the deployed properties | No matches | SC-001, AC 7 |
| 6 | Add `hpc.dao.oracle.password=wrong` back to a properties file and restart | Starts. The secret is used (no fallback) | TN-001, FR-013 |
| 7 | Register a system account (`PUT /systemAccount`) | Reload works. The logs show no new reads of `DEV/ORACLE`, `DEV/LDAP` or `DEV/JWT` | FR-016 |
| 8 | Trino auto-tiering search and AWS S3 archive upload and download | Unchanged | SC-005, AC 5 |
| 9 | One at a time, on a test prefix (e.g. `DEVX` on a local or isolated app): `ORACLE` missing; `ORACLE` without `key`; `LDAP` with `key`; `JWT` with `username`; `JWT` with `key: ""`; `ORACLE` with an extra field named like a value; not a JSON object; IAM read denied; wrong region | The app fails to start. The error names the system, the secret and the field where applicable, and extra fields are counted but not named. No value appears in the logs, and no DB query, scheduled task or request ran (check the Oracle listener/audit log and the app logs) | SC-004, AC 6 |
| 10 | Wrong Oracle password in `DEVX/ORACLE` | Startup fails with "Failed to connect to the Oracle DB with the credentials from the secrets store", with no driver text | Edge Case, FR-011 |

Restore the DEV secrets after scenario 9 if any were changed. Prefer a separate prefix, so that DEV1
and DEV2 are not affected.

## 6. Rollback

Redeploy the previous release. Before the § 4 cleanup, nothing else is needed: the external file
still has the 6 keys and `hpc.service.systemAccount.aws.region`. After it, restore the external file
from the backup first (`cp` the backup over the file, then restore the file's owner and mode). The added `hpc.integration.secrets.region` and the secrets can stay: the
previous release doesn't read them.
