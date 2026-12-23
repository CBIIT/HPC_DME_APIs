# Implementation Plan: Trino and AWS archive credentials served only from the secrets store

**Jira**: [HPCDATAMGM-2256](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2256) | **Branch**: `features/HPCDATAMGM-2256` | **Date**: 2026-12-14 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/HPCDATAMGM-2256/spec.md`

## Summary

The Trino credentials and the AWS S3 archive access key/secret key are read only from AWS Secrets
Manager, in one standard format (`{"username": ..., "password": ...}`, exactly those two keys), under a
name computed as `<environmentPrefix>/<HpcIntegratedSystem>[/<discriminator>]`. Secrets access moves out
of `HpcSystemAccountLocator` (which today uses AWS SDK v1 directly, authenticates with the S3 archive
account and writes keys back to the DB) into a new `HpcSecretsProxy` integration interface with an
SDK v2 implementation that uses the host's default credentials chain. The locator overlays the AWS
secret in memory on the `AWS` row (never writing the DB), applies the `TRINO` secret to the Trino data
source through a new downward DAO call, and swaps its maps only after a fully successful reload. Trino
credential properties, `useSecretsManager` and `secretName` are removed; one non-secret property,
`hpc.integration.secrets.environmentPrefix`, is added. See [research.md](./research.md) (D1–D11).

## Technical Context

**Language/Version**: Java 21

**Primary Dependencies**: Spring 6, JAXB (XSD-generated model), AWS SDK v2 – adds `software.amazon.awssdk:secretsmanager` (existing BOM 2.54.12); Jackson (existing) for secret parsing; removes AWS SDK v1 `aws-java-sdk-secretsmanager`

**Storage**: Oracle `HPC_SYSTEM_ACCOUNT` (read only by this feature; no schema change); Trino (connection credentials only); archives: AWS S3 (credentials source only)

**External Integrations**: AWS Secrets Manager (read-only `GetSecretValue`)

**Testing**: JUnit 5 + Mockito unit tests in `hpc-integration-impl` and `hpc-dao-impl` (new JUnit 5 setup), `hpc-app-service-impl`; `mvn clean install` in `src/hpc-server`; DEV1 validation per [quickstart.md](./quickstart.md)

**Target Platform**: Linux servers (API WAR + scheduler WAR + scheduler-migration WAR), deployed DEV → UAT → PROD via Jenkins

**Project Type**: REST web service (server-side only change)

**Affected Projects**: hpc-server

**Performance Goals**: N/A – at most 2 `GetSecretValue` calls per app start or reload

**Constraints**: Tech Notes TN-001 to TN-013 (see compliance table); no fallback to properties/DB; no credential values in logs/errors; no DB writes of credentials; no schema change; additive-only domain type change; read identity from the host, not configuration

**Scale/Scope**: 3 WARs × environments (DEV1, DEV2, UAT1, UAT2, PROD); 2 secrets per environment prefix

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.* Re-checked after Phase 1: all PASS.

- [x] **I. Layered architecture**: PASS – the locator (app service) calls down to `HpcSecretsProxy` (integration) and `HpcTrinoConnectionDAO` (DAO); the Trino DAO no longer `depends-on` the app-layer locator and never calls up (TN-011). Scheduler code unchanged.
- [x] **II. Contract-first API**: PASS – `TRINO` added to `HpcIntegratedSystem` in `HpcUserTypes.xsd` (additive); proxy/DAO interfaces use domain types only; no DTO change.
- [x] **III. Data integrity**: PASS – no Oracle schema change (TN-012), so no migration script; no new SQL; the feature no longer writes `HPC_SYSTEM_ACCOUNT`; Trino stays read-only. Partial failure: reload is build-then-swap.
- [x] **IV. Security**: PASS – removes the raw-secret log line and DB write-back; errors name system/secret/key only; read identity from the host role, not properties/DB; Trino password removed from properties; no new third-party library (v2 module from the existing BOM, test libraries already used).
- [x] **V. Testing**: PASS – unit tests for the proxy (format/naming/errors, no values in messages), the locator (overlay, conditional reads, swap, no DB write) and the DAO row mapper/Trino connection; no Postman change (no endpoint change); live AWS/Trino only in DEV validation.
- [x] **VI. Integration isolation**: PASS – fixes the existing violation: the SDK moves from `hpc-app-service-impl` to `hpc-integration-impl` behind `HpcSecretsProxy`; SDK v2 only. AWS implementations grouped under `integration.aws.*`; the principle's `s3.v2` package reference is updated to `aws.s3.v2` (patch amendment).
- [x] **VII. Clients**: N/A – no REST, Web, CLI or `dm_*` change (spec Client Impact: no change).
- [x] **Documentation**: PASS – Admin Guide and `AWS IAM Key Rotation.docx` updates identified (spec Documentation Impact); API Spec/User Guide unchanged.

## Tech Notes Compliance

| TN | Tech Note (short) | How the plan follows it (section) | Status |
|----|-------------------|-----------------------------------|--------|
| TN-001 | No fallback to properties or DB | Detailed Design § Locator: AWS row credentials replaced by the secret, Trino properties removed, any read failure throws; Configuration & Deployment § Properties | PASS |
| TN-002 | `TRINO` enum value; no Trino row; `hpc.dao.trino.available` stays the switch | Detailed Design § `HpcUserTypes.xsd`, § Locator (reads `TRINO` secret only when available; a stray `TRINO` row is ignored for Trino) | PASS |
| TN-003 | `AWS` row stays source of configured + non-credential attributes | Detailed Design § Locator: overlay on copies of rows loaded from DB; AWS secret read only if the row exists | PASS |
| TN-004 | Name computed from prefix + enum value; never configured/stored | System Integration § naming; [contracts/secret-format-and-naming.md](./contracts/secret-format-and-naming.md); `secretName` removed | PASS |
| TN-005 | Extensible with per-row discriminator | `HpcSecretsProxy` discriminator overload; contract naming rule | PASS |
| TN-006 | Prefix from existing property, else new non-secret property in all 3 files | Configuration & Deployment § Properties: none exists → new `hpc.integration.secrets.environmentPrefix` in all 3 files (research D3) | PASS |
| TN-007 | Standard format: exactly `username`/`password`, verbatim; mapping in connecting code | Detailed Design § `HpcSecretsProxyImpl` strict parse; locator maps `username`→access key ID, `password`→secret key via existing `HpcIntegratedSystemAccount` fields | PASS |
| TN-008 | Read identity separate from S3 account; not in properties/DB | System Integration § `DefaultCredentialsProvider` (host IAM role); Hardware Architecture § IAM role | PASS |
| TN-009 | Store replaceable by new implementation + configuration only | System Integration § `HpcSecretsProxy` interface; bean `hpcSecretsProxy` class swap | PASS |
| TN-010 | SDK v2; remove v1 Secrets Manager client and dependency | Detailed Design § poms; Security § dependencies | PASS |
| TN-011 | Persistence layer does not call up into app services | Detailed Design § `HpcTrinoConnectionDAO` (app → DAO call); `depends-on` removed | PASS |
| TN-012 | No schema change; works with/without nullable/cleared columns | Database Design N/A; Detailed Design § `HpcSystemAccountDAOImpl` null-safe decrypt; AWS row credentials ignored | PASS |
| TN-013 | Only true secrets in store; extra key invalid until a story extends the format | Detailed Design § strict key set, error counts (doesn't name) unexpected keys; non-secret Trino settings stay in properties | PASS |

## Project Structure

### Documentation (this feature)

```text
specs/HPCDATAMGM-2256/
├── spec.md
├── plan.md              # This file
├── research.md          # Phase 0: decisions D1–D11
├── data-model.md        # Phase 1: secret, prefix, enum value, overlay, reload states
├── quickstart.md        # Phase 1: tests, secret provisioning, DEV validation
├── contracts/
│   ├── secrets-proxy.md               # HpcSecretsProxy + HpcTrinoConnectionDAO contracts
│   ├── secret-format-and-naming.md    # secret name and JSON format
│   └── properties-changes.md          # removed/added properties, Spring wiring
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks (not created here)
```

### Source Code (repository root)

```text
src/hpc-server/
├── pom.xml                                         # remove v1 aws-java-sdk-secretsmanager
├── hpc-domain-types/src/main/resources/schema/HpcUserTypes.xsd   # HpcIntegratedSystem += TRINO
├── hpc-integration-api/  gov.nih.nci.hpc.integration.HpcSecretsProxy                  # new
├── hpc-integration-impl/
│   ├── pom.xml                                     # + v2 secretsmanager, + test deps
│   ├── gov.nih.nci.hpc.integration.aws.secretsmanager.impl.HpcSecretsProxyImpl      # new
│   ├── gov.nih.nci.hpc.integration.aws.s3.v1.impl.*   # moved from integration.s3.v1.impl (3 classes)
│   ├── gov.nih.nci.hpc.integration.aws.s3.v2.impl.*   # moved from integration.s3.v2.impl (6 classes)
│   ├── src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml   # + hpcSecretsProxy; S3 class names
│   └── src/test/java/.../aws/secretsmanager/impl/HpcSecretsProxyImplTest.java      # new
├── hpc-common/           gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics            # new (+ test)
├── hpc-dao-api/          gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO                    # new
├── hpc-dao-impl/
│   ├── gov.nih.nci.hpc.dao.trino.impl.HpcTrinoConnectionDAOImpl                       # new
│   ├── gov.nih.nci.hpc.dao.trino.impl.HpcAutoTieringDAOImpl                           # remove dbConnect
│   ├── gov.nih.nci.hpc.dao.oracle.impl.HpcSystemAccountDAOImpl                        # null-safe decrypt
│   ├── src/main/resources/META-INF/spring/hpc-dao-impl-beans-configuration.xml       # Trino wiring
│   └── src/test/java/.../dao/...                                                      # new tests
├── hpc-app-service-impl/
│   ├── pom.xml                                     # remove v1 secretsmanager, commons-dbcp2
│   ├── gov.nih.nci.hpc.service.impl.HpcSystemAccountLocator                           # refactor
│   └── src/test/java/.../HpcSystemAccountLocatorTest.java                             # rewrite
├── hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties
├── hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties
├── hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties
├── hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-configuration.xml   # mock beans if needed
├── hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-mock.xml            # S3 class names
└── .github/copilot-instructions.md                                                       # integration package names

.specify/memory/constitution.md                                                           # s3.v2 → aws.s3.v2 (patch amendment)
utils/secrets-rollout/    hpc_secrets_common.py, hpc_secret_provision.py, tests/, README.md   # new operator tool
```

**Structure Decision**: hpc-server only. Secrets access is a new integration proxy (integration-api/impl);
Trino credential application is a new DAO (dao-api/impl); the locator in app-service-impl orchestrates
both. `hpc-domain-types` gains one enum value. Integration implementation packages are grouped by
integrated party, then service: the new `aws.secretsmanager.impl` and the existing S3 packages moved to
`aws.s3.v1.impl` / `aws.s3.v2.impl` (research D11; rename only, no behaviour change). No REST, bus,
scheduler code, Web, CLI or Postman change.

## Design

### Architecture

#### Hardware Architecture

N/A – no new servers. Per environment, the servers running the 3 WARs need an AWS identity available
through the default credentials chain (EC2 instance profile / IAM role, or the standard AWS environment
on the host) with `secretsmanager:GetSecretValue` (and `kms:Decrypt` if a customer-managed key is used)
on `arn:aws:secretsmanager:<region>:<account>:secret:<prefix>/*` only. Network egress to the Secrets
Manager endpoint for `hpc.service.systemAccount.aws.region`.

#### Software Architecture

```text
Spring init: reload()   /   HpcSecurityService.addSystemAccount: writeAndReload(write)
        │                          (write + reload in one Oracle transaction; publish after commit)
        ▼
HpcSystemAccountLocator (app) ──► HpcSystemAccountDAO (Oracle)   : rows (AWS row = configured + attributes)
        │                    ──► HpcSecretsProxy (integration)  : AWS secret (only if AWS row), TRINO secret (only if Trino available)
        │                    ──► HpcTrinoConnectionDAO (DAO)    : test Trino credentials (SELECT 1, separate connection)
        │                    ──► HpcDataManagementConfigurationLocator.prepare() : load + validate configurations
        ▼  (after the commit; can't fail)
Trino pool replaced (if credentials changed) → volatile maps swapped in → configurations published → consumers (HpcDataTransferServiceImpl, HpcDataTieringServiceImpl, …) unchanged
```

`HpcSecretsProxyImpl` → AWS SDK v2 `SecretsManagerClient` (DefaultCredentialsProvider, configured region)
→ AWS Secrets Manager.

### Detailed Design

| Project/Module | Class / File | Change | Purpose |
|----------------|--------------|--------|---------|
| hpc-server/hpc-domain-types | `HpcUserTypes.xsd` | modified | Add `TRINO` to `HpcIntegratedSystem` (TN-002) |
| hpc-server/hpc-integration-api | `HpcSecretsProxy` | new | `getSystemAccountCredentials(system)` and `(system, discriminator)` → `HpcIntegratedSystemAccount` (username/password, `integratedSystem` set); `throws HpcException` |
| hpc-server/hpc-integration-impl | `aws.secretsmanager.impl.HpcSecretsProxyImpl` | new | SDK v2 client (DefaultCredentialsProvider, region); constructor args prefix + region; validate prefix (non-blank, letters, digits and `_+=.@-` only (no `/`)); build name; `GetSecretValue`; strict Jackson parse; map every failure to `SPRING_CONFIGURATION_ERROR` naming system/secret/key, never values or SDK messages that could include values; log info "Read secret <name>" without values. Package-private parse method for unit tests |
| hpc-server/hpc-integration-impl | `s3.v1.impl.*` → `aws.s3.v1.impl.*`; `s3.v2.impl.*` → `aws.s3.v2.impl.*` | moved | Package convention `integration.<party>.<service>[.<version>].impl` (research D11); `git mv` + `package` lines only |
| hpc-server/hpc-integration-impl | `pom.xml` | modified | + `software.amazon.awssdk:secretsmanager`; + Mockito test deps (`mockito-core`, `mockito-junit-jupiter`; JUnit 5 api/engine already present) |
| hpc-server/hpc-integration-impl | `hpc-integration-beans-configuration.xml` | modified | Bean `hpcSecretsProxy` with `${hpc.integration.secrets.environmentPrefix}`, `${hpc.service.systemAccount.aws.region}`; S3 bean class names → `aws.s3.v2.impl` (and the commented-out v1 beans → `aws.s3.v1.impl`) |
| hpc-server/hpc-integration-impl | `HpcSecretsProxyImplTest` | new | Valid; name with/without discriminator; invalid prefix/discriminator; missing/empty/non-string field; extra key (counted, not named); old AWS and Trino formats; non-object; invalid JSON; binary-only; ResourceNotFound, AccessDenied, SdkClientException; assert no value in any message |
| hpc-server/hpc-dao-api | `HpcTrinoConnectionDAO` | new | `void testConnection(String username, String password) throws HpcException`; `void applyCredentials(String username, String password)` (can't fail) |
| hpc-server/hpc-dao-impl | `trino.impl.HpcTrinoDataSource` | new | `AbstractDataSource` bean `hpcTrinoDataSource` (`driverClassName`, `url`, `maxTotal`) delegating to a `volatile` dbcp2 `BasicDataSource`; fails closed (`SQLException`) until credentials are applied; `replacePool(u, p)` (synchronized) builds a new pool that connects lazily, swaps it in and closes the old one (borrowed connections close on return; a close failure is logged by class name only); `getConnection()` retries once on the new pool if the pool it read was closed by a swap; `close()` is the destroy method |
| hpc-server/hpc-dao-impl | `trino.impl.HpcTrinoConnectionDAOImpl` | new | `@Qualifier("hpcTrinoDataSource") HpcTrinoDataSource`; `testConnection`: run a bounded (30 s) `SELECT 1` on a separate connection opened with the pool's URL and the driver registered with the `DriverManager` (the driver connects lazily; reusing it avoids leaking a driver's HTTP client per reload); the pool is not touched. `applyCredentials` (synchronized, can't fail): no-op when the pool already uses the credentials, so reloads for other system accounts don't interrupt Trino queries; otherwise `replacePool` (no restart, so no connection is opened while applying). `testConnection` throws `DATABASE_ERROR`/`VAST` on failure (no values, no driver message and no driver exception as cause; only the SQL state and vendor error code of the driver's (deepest) `SQLException` and the cause chain's class names are logged, through the shared `gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics` (hpc-common)) – keeps `VAST` to match the existing Trino DAO; `TRINO` is used only to name the secret (FR-005) |
| hpc-server/hpc-dao-impl | `trino.impl.HpcAutoTieringDAOImpl` | modified | Remove private `dbConnect` (and now-unused `trinoAvailable`/logger if unused) – connection test moves to `testConnection` |
| hpc-server/hpc-dao-impl | `oracle.impl.HpcSystemAccountDAOImpl` | modified | Row mapper identifies the system first and does not read AWS `USERNAME`/`PASSWORD`; updating an AWS row changes metadata only and preserves those legacy credentials for rollback; for other systems, decrypt `PASSWORD` only if bytes are non-null/non-empty, else set it to `null` (TN-012) |
| hpc-server/hpc-dao-impl | `hpc-dao-impl-beans-configuration.xml` | modified | `hpcTrinoDataSource` becomes `trino.impl.HpcTrinoDataSource` without `username`/`password`; remove `init-method`/`depends-on` (+ comment) from `hpcTrinoAutoTieringDAO`; add bean `hpcTrinoConnectionDAO`; add `hpcOracleTransactionManager` (`JdbcTransactionManager` on `hpcOracleDataSource`) and `hpcOracleTransactionTemplate` for programmatic transactions (no `tx:annotation-driven`, so existing `@Transactional` annotations stay inert) |
| hpc-server/hpc-dao-impl | tests (`HpcSystemAccountDAOImplTest`, `HpcTrinoConnectionDAOImplTest`, `HpcTrinoDataSourceTest`) | new | AWS username/password are not read or overwritten on metadata updates, and legacy AWS password is not decrypted; null/empty non-AWS `PASSWORD` → null, no decrypt call; non-empty non-AWS password is decrypted; the test query runs on a separate connection and never touches the pool; a failure is reported without values or the `SQLException` as cause; unchanged credentials keep the pool; changed credentials replace it and close the old one; the data source fails closed before credentials are applied and retries on the new pool after a swap |
| hpc-server/hpc-dao-impl | `pom.xml` | modified | + JUnit 5 (`junit-jupiter-api`, `-engine`) and Mockito (`mockito-core`, `mockito-junit-jupiter`) test deps (module had only JUnit 4) |
| hpc-server/hpc-app-service-impl | `HpcSystemAccountLocator` | modified | See below |
| hpc-server/hpc-app-service-impl | `pom.xml` | modified | Remove `aws-java-sdk-secretsmanager` and `commons-dbcp2` (only the locator used them) |
| hpc-server/hpc-app-service-impl | `HpcSecurityServiceImpl` | modified | `addSystemAccount` passes its update/upsert to `HpcSystemAccountLocator.writeAndReload`, so a failed reload rolls the write back (a retry doesn't add a second Globus row) |
| hpc-server/hpc-app-service-impl | `HpcSystemAccountLocatorTest` | rewritten | Mocks `HpcSystemAccountDAO`, `HpcSecretsProxy`, `HpcTrinoConnectionDAO`, `HpcDataManagementConfigurationLocator`, `TransactionTemplate`; covers rollback on a write, secret, Trino test, configuration or commit failure (including a commit failure translated to a `DataAccessException`): previous snapshot kept, nothing applied before the commit, no driver exception or message in the error |
| hpc-server/hpc-app-service-impl | `HpcDataManagementConfigurationLocator` | modified | `reload()` = `prepare()` (load and validate into a new `Configurations` snapshot; throws) + `publish(snapshot)` (one volatile reference swap); implements `Map` read views from that same immutable snapshot, so readers never combine maps from separate reloads |
| hpc-server/hpc-app-service-impl | `HpcDataManagementConfigurationLocatorTest` | modified | JUnit 4 → JUnit 5 (the module runs only the JUnit Platform, so it didn't run); a failed reload keeps the published configurations; a reload replaces them; published map views are immutable and remain coherent |
| hpc-server | `pom.xml` | modified | Remove v1 `aws-java-sdk-secretsmanager` from dependencyManagement; update the v1 TODO comment |
| hpc-server | 3 properties files | modified | See Configuration & Deployment |
| hpc-server/hpc-ws-rs-test | `hpc-ws-rs-test-configuration.xml` | modified if needed | Provide mock `hpcSecretsProxy`/`hpcTrinoConnectionDAO`/`hpcOracleTransactionTemplate` beans (in `hpc-ws-rs-test-mock.xml`) since the context wires the locator's dependencies |
| hpc-server/hpc-ws-rs-test | `hpc-ws-rs-test-mock.xml` | modified | S3 class names → `aws.s3.v1.impl` |
| hpc-server/hpc-common | `util.HpcSqlExceptionDiagnostics` | new | Describes a JDBC failure without messages: SQL state and error code of the deepest `SQLException` (dbcp2 wraps the driver's) and the cause chain's class names, bounded for cyclic chains. Shared by the Trino (and Oracle) connection DAOs |
| repo | `utils/secrets-rollout/hpc_secret_provision.py` (+ `hpc_secrets_common.py`, tests) | new | Operator tool (Python 3.6+, stdlib): creates or verifies a secret without echoing values (stops if the echo can't be turned off); only the system's exact field set; owner-only temporary file; stops on any AWS error, reported only by a recognized AWS error code when AWS CLI v2 exits 254 with that operation's error line (anything else is an unrecognized error, never "not found"); invalid `--name`/`--fields` exit 2; never overwrites an existing secret, re-reading it after the values are entered; reads back to verify. Tested against a fake AWS CLI (quickstart.md §1–2) |
| hpc-server | `.github/copilot-instructions.md` | modified | Integration section: `aws.s3.v1`, `aws.s3.v2`, `aws.secretsmanager`; Trino section: credentials from secret `<prefix>/TRINO` via `HpcTrinoConnectionDAO.testConnection`/`applyCredentials`, no `dbConnect` init-method or `username`/`password` properties |
| repo | `.specify/memory/constitution.md` | modified | Principle VI: `s3.v2` → `aws.s3.v2` (patch amendment, version bump + Sync Impact Report) |

**`HpcSystemAccountLocator` refactor** (research D5):

- Remove: v1 imports, json-simple, `refreshAwsSecret()`, `secretName`, `useSecretsManager`, `region`,
  `TRINO_*` constants, `BasicDataSource trinoDataSource`, all `systemAccountDAO.update` calls.
- Add: `@Autowired HpcSecretsProxy secretsProxy`, `@Autowired HpcTrinoConnectionDAO trinoConnectionDAO`,
  keep `@Value("${hpc.dao.trino.available:true}") Boolean trinoAvailable`.
- The 3 maps are held in one `SystemAccounts` snapshot in a `volatile` field; `reload()` prepares
  under the shared `RELOAD_LOCK`:
  1. Build local maps via `initSystemAccountsData(map)` / `initDataTransferAccountsData(maps)` (same
     queries; multi map built fresh, which also fixes accumulation across reloads).
  2. Collect accounts with `integratedSystem == AWS` from the new maps; if any, call
     `secretsProxy.getSystemAccountCredentials(AWS)` once and set `username`/`password` on each (the
     objects are fresh from the DAO, never shared with the published maps).
  3. If `trinoAvailable`, `trinoConnectionDAO.testConnection(trino.getUsername(), trino.getPassword())`
     with the `TRINO` secret.
  4. `dataMgmtConfigLocator.prepare()` (load and validate all related configurations into one new
     immutable `Configurations` snapshot; the locator's `get`, `values`, `keySet`, `size` and
     `entrySet` views all read from the same published snapshot).
  5. Apply (can't fail): `trinoConnectionDAO.applyCredentials(...)` (if Trino is available), publish
     the new `SystemAccounts` snapshot, then publish the new configuration snapshot.
  Steps 1–4 (`prepareReload`) change nothing that is in use; any `HpcException` from them propagates
  before step 5, so the current accounts, configurations and Trino pool are kept. At startup it fails
  the context (init-method).
- Both `reload()` and `writeAndReload(write)` hold the shared `RELOAD_LOCK` from preparation through
  publication. A direct `dataMgmtConfigLocator.reload()` uses the same lock. This serializes writers
  so a slow, stale preparation cannot overwrite a newer snapshot. Under the separate, short-held
  `PUBLICATION_LOCK`, system accounts and configurations are swapped together; transfer readers
  capture that pair under the lock, then select pools and query Globus usage outside it. Readers
  therefore continue using the last published snapshots during reload preparation.
- `getSystemAccountCount` returns 1 for a singular Globus account, 0 when no Globus account is
  configured, or the selected classifier pool size when accounts are pooled.
- `writeAndReload(write)` (serialized by `RELOAD_LOCK`, used by `HpcSecurityServiceImpl.addSystemAccount`) runs the
  write and steps 1–4 in one `hpcOracleTransactionTemplate` transaction (the DAOs' `JdbcTemplate`
  joins it, so step 1 reads the uncommitted write), then step 5 after the commit. Any failure in the
  write, steps 1–4 or the commit rolls the write back and keeps the current accounts, configurations
  and Trino pool; the `HpcException` is rethrown unchanged, and a transaction failure – a
  `TransactionException` or a `DataAccessException` (`JdbcTransactionManager` translates commit
  failures) – becomes `DATABASE_ERROR`/`ORACLE` with no driver exception or message (logged as SQL
  state, error code and class chain).
- Ordering: only the test query runs before the commit; the Trino pool is replaced after it, so a
  rolled-back registration never changes the pool. The replaced pool is closed; its borrowed
  connections close when returned, and in-flight queries finish on them.

### API Design

N/A – no endpoint, request or response change. `HpcIntegratedSystem` gains `TRINO` (additive, visible in
system-account DTOs only as an allowed value).

### User Interface Design

N/A – no UI change.

### System Integration

- **AWS Secrets Manager** via new `HpcSecretsProxy` (integration-api) / `HpcSecretsProxyImpl`
  (integration-impl, `gov.nih.nci.hpc.integration.aws.secretsmanager.impl`), bean `hpcSecretsProxy`. Reusable by
  2257/2258/2263/2265; replacing the store = new implementation class + bean class change (TN-009).
- **Naming**: `<prefix>/<HpcIntegratedSystem.value()>[/<discriminator>]` – details in
  [contracts/secret-format-and-naming.md](./contracts/secret-format-and-naming.md).
- **Read identity**: `DefaultCredentialsProvider` (host role / standard AWS environment) – never the
  `AWS` row or properties (TN-008).
- **Trino**: new `HpcTrinoConnectionDAO` applies credentials to `hpcTrinoDataSource`.
- No `HpcDataTransferType` registration or scheduler task change.
- Contracts: [contracts/secrets-proxy.md](./contracts/secrets-proxy.md).

### Database Design

#### Database Objects

N/A – no schema change (TN-012). `HPC_SYSTEM_ACCOUNT` is read as today; the `AWS` row's
`USERNAME`/`PASSWORD` are ignored. Optional operational SQL (nullable columns, clearing the AWS row) is
documented in [quickstart.md](./quickstart.md) and the Admin Guide, not delivered as a migration.

#### Stored Programs

N/A – none.

#### Migration Scripts

N/A – no schema change (TN-012); columns are dropped in HPCDATAMGM-2266.

### Failure Handling & Recovery

- Startup: any secret error (missing, access denied, unreachable, invalid format, extra key) or Trino
  connect failure throws from the locator's `init-method`, so the WAR fails to start with a message
  naming system, secret and key (FR-011).
- Registration (`registerSystemAccount`): `addSystemAccount` writes the account and reloads the
  accounts in one Oracle transaction (`HpcSystemAccountLocator.writeAndReload`); if the reload fails
  (e.g. an unreadable or invalid AWS secret, a Trino failure) or the commit fails, the write is
  rolled back and the previous accounts stay in use, so the next reload or restart doesn't fail on
  it and a retry doesn't add a duplicate row. An initial AWS insert stores the submitted credentials
  for compatibility; while rollback is possible, supply an active key allowed to read the old-format
  AWS secret. An existing AWS row is updated only for metadata: the request does not replace or
  validate its stored credentials. In both cases this release uses credentials from Secrets Manager.
- Runtime reload (after `registerSystemAccount`): the exception propagates to the caller. If loading
  the accounts, reading a secret, the Trino test, loading the data management configurations or the
  commit fails, the write is rolled back and the previous snapshot, configurations and Trino pool stay
  in use (build-then-swap); nothing is applied until the commit succeeds, and applying can't fail.
- Not-configured cases: Trino disabled → no `TRINO` read, no Trino test (FR-009); no `AWS` row → no AWS
  read (FR-010).
- In-flight transfers keep the credentials they started with; the old AWS key must stay active until
  all 3 apps have reloaded, in-flight transfers have finished, and presigned upload and download URLs already issued with the old key have expired (the longest configured URL expiration, e.g. the S3 configuration's `UPLOAD_REQUEST_URL_EXPIRATION` hours, after the last app reload) or been replaced (Admin Guide and
  `AWS IAM Key Rotation.docx` rotation procedure).
- Mixed-version rollout (e.g. DEV1 migrated, DEV2 still on the previous release, sharing one key): a
  rotation that updates only `<prefix>/AWS` leaves the old-format secret stale. Until every consumer has
  migrated, either update both secret formats and reload every app (new and previous release) while
  keeping the key stored in the AWS row usable, or defer the rotation.
- Rollback: redeploy the previous release with its old properties, old-format secrets and `AWS` row
  credentials (it reads the old secret with them), which are kept until every environment has migrated
  and the rollback window has closed (spec Operational Impact). The new release no longer refreshes the
  row, so a rotation can leave it holding the old key. Until the rollback window closes, do not
  deactivate the key actually stored in the `AWS` row or remove its access to the old-format secret.
  Updating either secret or submitting a rotated key with a metadata update is not a substitute.
  Keep the old-format AWS secret current so a rolled-back app can read it, and keep the old Trino
  credential valid or update the `trino` secret with each Trino rotation. If the rollback credentials
  cannot be kept usable, defer the rotation.

### Security

- Authorization: unchanged; no new endpoint. Secrets read only by the app identity, limited by IAM to
  `<prefix>/*`.
- Secrets handling: values never logged or put in exception messages; SDK/Jackson exception messages
  not echoed; removes the existing raw-secret log line and DB write-back; Trino password removed from
  properties; `HpcSecretsProxyImplTest` asserts no value appears in messages.
- Input validation: prefix (non-blank, letters, digits and `_+=.@-` only (no `/`)) and discriminator (same characters, not trimmed) validated; secret structure strictly
  validated.
- Dependencies: adds `software.amazon.awssdk:secretsmanager` from the already-used v2 BOM (2.54.12, same
  CVE posture as the existing v2 modules); removes v1 `aws-java-sdk-secretsmanager`; test-only JUnit/
  Mockito already managed by the parent pom.

### Configuration & Deployment

- **Properties** (all 3 files – `hpc-server.properties`, `hpc-scheduler.properties`,
  `hpc-scheduler-migration.properties`; details in [contracts/properties-changes.md](./contracts/properties-changes.md)):
  - Add `hpc.integration.secrets.environmentPrefix=< Configure Me >` (e.g. `DEV`, `UAT`, `PROD`).
  - Remove `hpc.service.systemAccount.aws.secretName`, `hpc.service.systemAccount.aws.useSecretsManager`,
    `hpc.dao.trino.username`, `hpc.dao.trino.password`.
  - Keep `hpc.service.systemAccount.aws.region` (now the Secrets Manager region), `hpc.dao.trino.available`
    and the Trino host/port/url/maxActive/timezone.
- **Spring wiring**: `hpcSecretsProxy` (integration), `hpcTrinoConnectionDAO` (DAO); `hpcTrinoDataSource`
  without credentials; `hpcTrinoAutoTieringDAO` without `init-method`/`depends-on`; S3 beans keep their
  ids, only their class names move to `aws.s3.*`. `hpc.integration.s3.*` property keys are unchanged.
- **Deployment order**: per environment – (1) IAM read identity on the hosts, scoped to `<prefix>/*`;
  (2) create `<prefix>/TRINO` and `<prefix>/AWS` in the standard format; (3) update properties in all 3
  apps; (4) deploy API, scheduler, scheduler-migration (any order); (5) verify Trino and the AWS archive;
  (6) update the key-rotation automation before its next run; (7) after every environment that uses
  the old secrets has migrated and the rollback window has closed, delete the old secrets; optionally
  make columns nullable and clear the AWS row (not earlier: the previous release needs the row). Until
  then, rotations must update both secret formats, reload all apps and keep the key stored in the
  `AWS` row and the old Trino credential valid, or be deferred (§ Failure Handling).

## Complexity Tracking

None – no constitution violations or Tech Note deviations.
