# Quickstart: Validate HPCDATAMGM-2256

See [plan.md](./plan.md), [contracts/](./contracts/) and [data-model.md](./data-model.md).

## Prerequisites

- JDK 21, Maven; Python 3.6+ and AWS CLI v2 with rights to read and create secrets in the DEV
  account (operators only).
- DEV hosts with an IAM role allowing `secretsmanager:GetSecretValue` on `<prefix>/*`
  ([contracts/secret-format-and-naming.md](./contracts/secret-format-and-naming.md)).

## 1. Unit tests

```bash
cd src/hpc-server
mvn -B -pl hpc-common,hpc-integration-impl,hpc-dao-impl,hpc-app-service-impl -am package \
  -Dtest='HpcSqlExceptionDiagnosticsTest,HpcSecretsProxyImplTest,HpcTrinoConnectionDAOImplTest,HpcSystemAccountDAOImplTest,HpcDataManagementConfigurationLocatorTest,HpcSystemAccountLocatorTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -B clean install    # full build
# No v1 Secrets Manager SDK on the classpath (fails if the tree can't be built or the SDK is found)
mvn -B -q -pl hpc-app-service-impl dependency:tree -DoutputFile=target/dependency-tree.txt \
  && ! grep -q aws-java-sdk-secretsmanager hpc-app-service-impl/target/dependency-tree.txt \
  && echo "OK: no v1 Secrets Manager SDK"
cd ../..
python3 -m unittest discover -s utils/secrets-rollout/tests   # operator tool
```

Expected: all pass, and the dependency check prints `OK: no v1 Secrets Manager SDK`.

## 2. Provision secrets (DEV, placeholders only – never commit values)

Run the operator tool from the repository root
([utils/secrets-rollout/README.md](../../utils/secrets-rollout/README.md); test it with
`python3 -m unittest discover -s utils/secrets-rollout/tests`). It accepts only the system's
fields (`username,password` for `TRINO` and `AWS`), asks for each value twice without echo (it stops
if the echo can't be turned off), stops on any AWS error other than "not found" (reported only by a
recognized AWS error code of a service error, never by CLI output), creates a missing secret
through an owner-only temporary file that it deletes even on SIGHUP/SIGTERM, reads it back, and
never changes an existing secret (it reads it again after the values are entered and checks that it
holds them):

```bash
utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/TRINO --fields username,password
utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/AWS --fields username,password
```

Expected: `CREATED <name> (version <id>)` or `EXISTS <name> (version <id>)` and exit status 0 for
both. On `STOPPED: <reason>` (exit 1), fix the cause and rerun before deploying. Trino: `username` =
Trino user, `password` = Trino password. AWS: `username` = access key ID, `password` = secret access
key.

## 3. Configure and deploy (DEV1)

In all 3 properties files: set `hpc.integration.secrets.environmentPrefix=DEV`; confirm the removed
keys are gone ([contracts/properties-changes.md](./contracts/properties-changes.md)). Deploy API,
scheduler and scheduler-migration (`/hpc-deploy`).

## 4. Validation scenarios

| # | Scenario | Expected | Covers |
|---|----------|----------|--------|
| 1 | Start all 3 apps; run an auto-tiering (Trino) search and an AWS S3 archive upload + download | Success; logs show secret names, no values | SC-001, AC 1 |
| 2 | `grep -E 'trino\.(username\|password)\|useSecretsManager\|aws\.secretName'` on deployed properties | No matches | SC-002, AC 10 |
| 3 | Back up the `AWS` row (`CREATE TABLE HPC_SYSTEM_ACCOUNT_AWS_BAK AS SELECT * FROM HPC_SYSTEM_ACCOUNT WHERE SYSTEM = 'AWS'`; values stay encrypted); set its `USERNAME`/`PASSWORD` to invalid values; restart; repeat #1; then restore the original values from the backup and drop it (the previous release needs them for rollback) | Still works | SC-001, AC 9 |
| 4 | Rotate `DEV/AWS` and `DEV/TRINO` to new valid credentials (always keep the old AWS key active until all 3 apps have reloaded, in-flight transfers have finished and presigned URLs issued with it have expired; in addition, until the rollback window closes, update the old-format `trino` and AWS secrets and keep the old Trino credential and the key stored in the `AWS` row valid); restart all 3 apps (registering a system account reloads only the API server, not the schedulers); repeat #1; compare the `AWS` row before/after | Works; row unchanged | SC-004, AC 5 |
| 5 | On a test prefix only (e.g. `DEVX` on a local or isolated app, never `DEV/*`), one at a time: secret missing (a prefix with no secret; don't delete a shared one); old format; missing `password`; empty `username`; extra key `host`; deny IAM read; wrong region | App fails to start; error names system, secret and the `username`/`password` field where applicable (extra keys counted, not named); no value in logs | SC-005, AC 8 |
| 6 | `hpc.dao.trino.available=false`, with `DEV/TRINO`, and on a test prefix without a `TRINO` secret | Starts; no `DEV/TRINO` read in CloudTrail/logs | SC-006, AC 6 |
| 7 | Remove the `AWS` row (test DB only), with `DEV/AWS`, and on a test prefix without an `AWS` secret | Starts; AWS secret not read | SC-006, AC 7 |
| 8 | DEV1 and DEV2 both `DEV`; a second prefix (e.g. `DEVX`) with its own secrets | Same-prefix apps read identical secrets; `DEVX` app reads only `DEVX/*` | SC-003, AC 4 |
| 9 | On a test DB, update metadata on an existing AWS account with different, nonempty test values in the request's credential fields | Metadata changes; the legacy columns stay unchanged | FR-013 |

For rollout and rotation, an initial AWS registration must supply an active key that can read the
old-format AWS secret while rollback remains possible. An update of an existing row only changes
metadata, even if a different key is submitted. Keep the key actually stored in the row active and
authorized until the rollback window closes; defer rotation if it cannot be kept usable.

`DEV/*` is shared by DEV1, DEV2 and local environments, so never delete or corrupt it for a negative
test. A deleted secret stays scheduled for deletion for its recovery window (7–30 days) and blocks
recreating the same name, so after the tests either restore a changed test secret
(`aws secretsmanager restore-secret` for a deleted one, `put-secret-value` for a changed one) or
remove a test-only secret with `aws secretsmanager delete-secret --force-delete-without-recovery`.

## 5. Optional operational SQL (after the rollback window closes)

The previous release reads its old-format secret, and so the S3 credentials, with the `AWS` row's
credentials. Clear the row only after every environment that uses it has migrated and the rollback
window has closed; until then a rollback needs valid values in the row.

```sql
ALTER TABLE HPC_SYSTEM_ACCOUNT MODIFY (USERNAME NULL, PASSWORD NULL);
UPDATE HPC_SYSTEM_ACCOUNT SET USERNAME = NULL, PASSWORD = NULL WHERE SYSTEM = 'AWS';
```

Keep the old-format secrets (`trino` and the former `secretName` secret) until every environment
that uses them (DEV2, UAT, PROD) has migrated and the rollback window has closed; only then delete them.
