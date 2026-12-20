# Quickstart: Validate HPCDATAMGM-2256

See [plan.md](./plan.md), [contracts/](./contracts/) and [data-model.md](./data-model.md).

## Prerequisites

- JDK 21, Maven; AWS CLI with rights to create secrets in the DEV account (operators only).
- DEV hosts with an IAM role allowing `secretsmanager:GetSecretValue` on `<prefix>/*`
  ([contracts/secret-format-and-naming.md](./contracts/secret-format-and-naming.md)).

## 1. Unit tests

```bash
cd src/hpc-server
mvn -B -pl hpc-integration-impl,hpc-dao-impl,hpc-app-service-impl -am package \
  -Dtest='HpcSecretsProxyImplTest,HpcTrinoConnectionDAOImplTest,HpcSystemAccountDAOImplTest,HpcSystemAccountLocatorTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -B clean install    # full build
```

Expected: all pass; no v1 Secrets Manager on the classpath:
`mvn -pl hpc-app-service-impl dependency:tree | grep -c aws-java-sdk-secretsmanager` → `0`.

## 2. Provision secrets (DEV, placeholders only – never commit values)

Put each value in an owner-only file outside the checkout, so it isn't in shell history or the
process arguments, then delete the files:

```bash
umask 077
cat > ~/dev-trino.json   # paste {"username":"<trino-user>","password":"<trino-password>"}, then Ctrl-D
cat > ~/dev-aws.json     # paste {"username":"<access-key-id>","password":"<secret-access-key>"}, then Ctrl-D
aws secretsmanager create-secret --region us-east-1 --name DEV/TRINO --secret-string file://$HOME/dev-trino.json
aws secretsmanager create-secret --region us-east-1 --name DEV/AWS --secret-string file://$HOME/dev-aws.json
rm -f ~/dev-trino.json ~/dev-aws.json
```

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
