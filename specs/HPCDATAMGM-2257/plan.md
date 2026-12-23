# Implementation Plan: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store

**Jira**: [HPCDATAMGM-2257](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2257) | **Branch**: `features/HPCDATAMGM-2257` | **Date**: 2026-12-18 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/HPCDATAMGM-2257/spec.md`

## Summary

The Oracle credentials, the LDAP service account credentials, the JWT signing key and the Oracle
encryption key move from the properties files of the 3 apps to the secrets store. They live in three
secrets, `<prefix>/ORACLE` {username, password, key}, `<prefix>/LDAP` {username, password} and
`<prefix>/JWT` {key}, which reuse the HPCDATAMGM-2256 naming and access.

- **Secret format and reading**: the standard secret format gains an optional `key` field. The new
  `HpcSecretsProxy.getSecret(system, fields)` requires exactly the fields each system's code asks for,
  and the existing AWS/Trino reads go through the same generic path, unchanged.
- **Startup loader**: a new app-layer `HpcSecretsLoader` runs once at startup, before any DB
  access, and passes the values down. It goes through a new `HpcOracleConnectionDAO` (pool
  credentials, encryptor key, test connection) and a new
  `HpcLdapAuthenticationProxy.setServiceAccountCredentials`, and keeps the JWT key for
  `HpcSecurityServiceImpl`, which signs and validates tokens with the same string as today.
- **Ordering and guard**: `depends-on` puts the loader before the locators and schedulers. A
  fail-closed guard on the Oracle data source and the encryptor makes sure nothing can touch the DB
  or encrypted data first.
- **Other changes**: `JWT` is added to `HpcIntegratedSystem`, and the 6 properties are removed. There
  is no schema, REST or client change.

See [research.md](./research.md) (D1–D9).

## Technical Context

**Language/Version**: Java 21

**Primary Dependencies**: Spring 6, JAXB (XSD-generated model), AWS SDK v2 Secrets Manager (existing, via `HpcSecretsProxy`), Apache Commons DBCP2 (existing), jjwt 0.12.5 (existing, unchanged usage), JNDI LDAP (existing); no new dependency

**Storage**: Oracle (connection credentials and encryption key only; no schema change, no re-encryption); archives: N/A

**External Integrations**: AWS Secrets Manager (read-only `GetSecretValue`), LDAP (service account credentials only)

**Testing**: JUnit 5 + Mockito unit tests in `hpc-integration-impl`, `hpc-dao-impl` and `hpc-app-service-impl` (setup from HPCDATAMGM-2256); `mvn clean install` in `src/hpc-server`; DEV1 validation per [quickstart.md](./quickstart.md)

**Target Platform**: Linux servers (API WAR + scheduler WAR + scheduler-migration WAR), deployed DEV → UAT → PROD via Jenkins

**Project Type**: REST web service (server-side only change)

**Affected Projects**: hpc-server

**Performance Goals**: N/A – 3 `GetSecretValue` calls and 1 test connection per app start

**Constraints**: Tech Notes TN-001 to TN-007 (see compliance table); no fallback to properties; no credential or key values in logs or errors; values used verbatim (existing tokens and encrypted data keep working); startup only (FR-016); no DB access before the Oracle credentials and key are applied; additive-only domain type change

**Scale/Scope**: 3 WARs × environments (DEV1, DEV2, UAT1, UAT2, PROD, local); 3 new secrets per environment prefix

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.* Re-checked after Phase 1: all PASS.

- [x] **I. Layered architecture**: PASS
  - Calls only go down. The app-layer loader calls `HpcSecretsProxy` and `HpcLdapAuthenticationProxy`
    (integration) and `HpcOracleConnectionDAO` (DAO).
  - The DAO layer never references an app bean (TN-006).
  - The scheduler WARs' `depends-on="hpcSecretsLoader"` is an ordering declaration in the
    composition-root XML, not a call. The scheduler code still calls only bus services.
- [x] **II. Contract-first API**: PASS
  - `JWT` is added to `HpcIntegratedSystem` (`HpcUserTypes.xsd`, additive).
  - New `HpcSystemSecret`/`HpcSecretField` in `hpc-domain-model` `HpcUser.xsd` (core only).
  - `HpcIntegratedSystemAccount` is not changed, because it is a DTO-visible type. No DTO or REST change.
- [x] **III. Data integrity**: PASS – no schema change, so no migration script; no new SQL. Encrypted data is untouched and the same key bytes are used (D4). Partial failure: all secrets are read before any is applied, and a startup failure stops the context before any DB read.
- [x] **IV. Security**: PASS
  - Removes 6 plain-text secrets from properties, and no new secret is committed.
  - Errors name the system, the secret and the field only. Unexpected field names, driver messages
    and SDK messages are never echoed, and secret holders are never logged (generated `toString()`, D5).
  - The guard fails closed. No new dependency.
- [x] **V. Testing**: PASS
  - Unit tests: proxy field sets and errors (no values in messages), `HpcOracleConnectionDAOImpl`
    (order, errors, second call), the `HpcOracleDataSource` and `HpcEncryptor` guards and key
    equivalence, `HpcSecretsLoader` (read-all-then-apply, failures, single call), `HpcSecurityServiceImpl`
    (tokens signed with the secret's key and with the pre-change form validate; another key is
    rejected), the LDAP setter and lookup guard, and the locator regression (no reads of the new secrets).
  - No Postman change, since there is no endpoint change. Live Oracle, LDAP and tokens are checked in
    DEV validation.
- [x] **VI. Integration isolation**: PASS – Secrets Manager stays behind `HpcSecretsProxy`, and LDAP stays behind `HpcLdapAuthenticationProxy`, in `hpc-integration-impl`. Both use HPC types only. No SDK in the app or DAO layers.
- [x] **VII. Clients**: N/A – no REST, Web, CLI or `dm_*` change (spec Client Impact: no change).
- [x] **Documentation**: PASS – the Admin Guide update is identified (spec Documentation Impact). The API Spec and User Guide are unchanged. `src/hpc-server/.github/copilot-instructions.md` gets the Oracle and LDAP secrets note (Configuration & Deployment).

## Tech Notes Compliance

| TN | Tech Note (short) | How the plan follows it (section) | Status |
|----|-------------------|-----------------------------------|--------|
| TN-001 | No fallback to properties | Configuration & Deployment § Properties: the 6 keys and their XML placeholders are removed, so nothing reads them. Detailed Design § `HpcSecretsLoader`: any secret error fails startup | PASS |
| TN-002 | Reuse 2256 secrets access, naming, format | System Integration: same `HpcSecretsProxy` bean, `<prefix>/<HpcIntegratedSystem>` naming, read identity and IAM scope; format extended, not replaced | PASS |
| TN-003 | Optional `key` field; a secret holds only its system's fields; the code for each system requires them; reused by 2258 | Detailed Design § `HpcSecretsProxy.getSecret(system, fields)`: the caller passes the system's field list and the secret must match it exactly. [contracts/secrets-proxy.md](./contracts/secrets-proxy.md) callers table. Generic for `IRODS` in 2258 | PASS |
| TN-004 | `ORACLE` {username, password, key}, `LDAP` {username, password}, `JWT` {key} | Detailed Design § loader field lists; [contracts/secret-format.md](./contracts/secret-format.md) | PASS |
| TN-005 | `JWT` enum value, no `HPC_SYSTEM_ACCOUNT` row | Detailed Design § `HpcUserTypes.xsd`; the loader never reads `HPC_SYSTEM_ACCOUNT` for these systems | PASS |
| TN-006 | Pool and encryptor stay in `hpc-dao-impl`; a higher layer reads the secret and passes it down, as for Trino | Detailed Design § `HpcOracleConnectionDAO` (mirrors `HpcTrinoConnectionDAO`), `HpcEncryptor.setKey`, `HpcOracleDataSource`; the loader (app layer) calls down; no DAO-to-app reference, including XML `depends-on` | PASS |
| TN-007 | Apply Oracle credentials and key at startup before any DB access; nothing runs with a missing or placeholder key | Detailed Design § Startup ordering: the loader's `init-method`, `depends-on` on every init-time DB reader, `dbConnect` removed, fail-closed guard on the data source and encryptor; Failure Handling | PASS |

## Project Structure

### Documentation (this feature)

```text
specs/HPCDATAMGM-2257/
├── spec.md
├── plan.md              # This file
├── research.md          # Phase 0: decisions D1–D9
├── data-model.md        # Phase 1: secret format extension, enum value, new types, startup states
├── quickstart.md        # Phase 1: tests, pre-deployment check, provisioning, DEV validation
├── contracts/
│   ├── secrets-proxy.md           # getSecret, HpcOracleConnectionDAO, LDAP method, loader
│   ├── secret-format.md           # ORACLE/LDAP/JWT secrets and the copy mapping
│   └── properties-changes.md      # removed properties, Spring wiring
├── checklists/requirements.md
└── tasks.md             # /speckit-tasks (not created here)
```

### Source Code (repository root)

```text
src/hpc-server/
├── hpc-domain-types/src/main/resources/schema/HpcUserTypes.xsd     # HpcIntegratedSystem += JWT
├── hpc-domain-model/src/main/resources/schema/HpcUser.xsd          # + HpcSystemSecret, HpcSecretField
├── hpc-integration-api/  gov.nih.nci.hpc.integration
│   ├── HpcSecretsProxy                     # + getSecret(system, fields)
│   └── HpcLdapAuthenticationProxy          # + setServiceAccountCredentials(username, password)
├── hpc-integration-impl/
│   ├── gov.nih.nci.hpc.integration.aws.secretsmanager.impl.HpcSecretsProxyImpl   # generic field-set parse
│   ├── gov.nih.nci.hpc.integration.ldap.impl.HpcLdapAuthenticationProxyImpl      # creds via setter + guard
│   ├── src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml   # LDAP args 10 → 8
│   ├── src/test/java/.../aws/secretsmanager/impl/HpcSecretsProxyImplTest.java       # + key/field-set cases
│   └── src/test/java/.../ldap/impl/HpcLdapAuthenticationProxyImplTest.java          # new
├── hpc-dao-api/          gov.nih.nci.hpc.dao.HpcOracleConnectionDAO                  # new
├── hpc-dao-impl/
│   ├── gov.nih.nci.hpc.dao.oracle.impl.HpcOracleConnectionDAOImpl                  # new
│   ├── gov.nih.nci.hpc.dao.oracle.impl.HpcOracleDataSource                         # new (guarded BasicDataSource)
│   ├── gov.nih.nci.hpc.dao.oracle.impl.HpcEncryptor                                # setKey + guard
│   ├── gov.nih.nci.hpc.dao.oracle.impl.HpcDataManagementConfigurationDAOImpl       # remove dbConnect
│   ├── src/main/resources/META-INF/spring/hpc-dao-impl-beans-configuration.xml      # Oracle wiring
│   └── src/test/java/.../dao/oracle/impl/{HpcOracleConnectionDAOImplTest,HpcEncryptorTest,HpcOracleDataSourceTest}.java  # new
├── hpc-app-service-impl/
│   ├── gov.nih.nci.hpc.service.impl.HpcSecretsLoader                         # new
│   ├── gov.nih.nci.hpc.service.impl.HpcSecurityServiceImpl                          # JWT key from loader
│   ├── src/main/resources/META-INF/spring/hpc-app-service-beans-configuration.xml   # loader + depends-on
│   └── src/test/java/.../service/impl/{HpcSecretsLoaderTest,HpcSecurityServiceImplTest,HpcSystemAccountLocatorTest}.java
├── hpc-scheduler/src/main/resources/WEB-INF/spring/{hpc-scheduler-beans-configuration.xml,hpc-scheduler.properties}
├── hpc-scheduler-migration/src/main/resources/WEB-INF/spring/{hpc-scheduler-migration-beans-configuration.xml,hpc-scheduler-migration.properties}
├── hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties
├── hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-mock.xml   # encryptor/LDAP bean args; loader and Oracle connection DAO mocks
└── .github/copilot-instructions.md                                              # Oracle/LDAP/JWT secrets note

utils/secrets-rollout/                       # operator tools (HPCDATAMGM-2256), Python 3.6+ stdlib
├── hpc_secrets_preflight.py                 # new: pre-deployment check (quickstart § 2)
├── hpc_secrets_cleanup.py                   # new: owner-only backup and check of the gated cleanup (quickstart § 4)
├── hpc_java_properties.py                   # new: java.util.Properties-compatible reader
├── README.md                                # + preflight and cleanup sections
└── tests/{test_hpc_secrets_preflight.py,test_hpc_secrets_cleanup.py,test_hpc_java_properties.py}   # new
```

**Structure Decision**: hpc-server only.
- The secrets read is generalized in the existing integration proxy (integration-api/impl), and the
  LDAP service credentials are passed down through the existing LDAP proxy interface.
- The Oracle credentials and encryption key are applied through a new DAO interface (dao-api/impl),
  mirroring Trino.
- A new app-layer loader orchestrates them once at startup.
- `hpc-domain-types` gains one enum value: `JWT` in `HpcIntegratedSystem` (`HpcUserTypes.xsd`).
- `hpc-domain-model` gains one enum and one type in `HpcUser.xsd` (see data-model.md):
  - `HpcSecretField` enum (`username`, `password`, `key`), the fields a caller asks
    `HpcSecretsProxy.getSecret` to require.
  - `HpcSystemSecret` type (`integratedSystem`, optional `username`, `password`, `key`), the
    result of `getSecret`; only the requested fields are set. Never logged (generated `toString`
    prints values).
- No REST, bus, scheduler Java, Web, CLI or Postman change.

## Design

### Architecture

#### Hardware Architecture

N/A – no new servers or network paths. The 3 new secrets are under the existing `<prefix>/*` IAM scope
from HPCDATAMGM-2256, so no IAM change is needed.

#### Software Architecture

```text
Spring context start (each WAR)
  hpcSecretsLoader.load()            ← created first: depends-on from locators + scheduler tasks
     │ 1. HpcSecretsProxy.getSecret(ORACLE,[username,password,key])
     │    HpcSecretsProxy.getSecret(LDAP,  [username,password])
     │    HpcSecretsProxy.getSecret(JWT,   [key])                 (all read before any is applied)
     │ 2. HpcOracleConnectionDAO.connect(u, p, key) ──► HpcEncryptor.setKey
     │                                              ──► bounded direct-driver test
     │                                              ──► HpcOracleDataSource.applyCredentials
     │ 3. HpcLdapAuthenticationProxy.setServiceAccountCredentials(u, p)
     │ 4. keep JWT key  ──► HpcSecurityServiceImpl (sign/parse via package-private getter)
     ▼
  locators reload() (Oracle reads, incl. encrypted HPC_SYSTEM_ACCOUNT; Trino/AWS secrets as in 2256)
  scheduler tasks init()  → @Scheduled jobs → CXF serves requests

Before step 2: HpcOracleDataSource.getConnection() and HpcEncryptor.encrypt/decrypt fail closed.
Runtime reload (addSystemAccount → HpcSystemAccountLocator.writeAndReload, 2256): never touches the loader.
```

### Detailed Design

| Project/Module | Class / File | Change | Purpose |
|----------------|--------------|--------|---------|
| hpc-server/hpc-domain-types | `HpcUserTypes.xsd` | modified | Add `JWT` to `HpcIntegratedSystem` (TN-005) |
| hpc-server/hpc-domain-model | `HpcUser.xsd` | modified | New `HpcSecretField` enum (`username`, `password`, `key`) and `HpcSystemSecret` {integratedSystem, username?, password?, key?} (research D5) |
| hpc-server/hpc-integration-api | `HpcSecretsProxy` | modified | + `HpcSystemSecret getSecret(HpcIntegratedSystem system, List<HpcSecretField> fields) throws HpcException` |
| hpc-server/hpc-integration-impl | `aws.secretsmanager.impl.HpcSecretsProxyImpl` | modified | JSON key names come from `HpcSecretField.value()` (no per-field constants). One private read-and-parse path by secret name and field list: exact field set; missing, empty or non-string fields named; extra fields counted. `getSecret` validates input (non-null, non-empty, no duplicates). `getSystemAccountCredentials` delegates with [username, password] and maps to `HpcIntegratedSystemAccount`, so its messages are unchanged |
| hpc-server/hpc-integration-impl | `HpcSecretsProxyImplTest` | modified | + ORACLE (3 fields), JWT (`key` only), LDAP with `key` rejected, JWT with `username` rejected, AWS/Trino with `key` rejected, empty `key`, extra field named like a value not echoed, invalid field list. The existing cases are unchanged |
| hpc-server/hpc-integration-api | `HpcLdapAuthenticationProxy` | modified | + `void setServiceAccountCredentials(String username, String password) throws HpcException` |
| hpc-server/hpc-integration-impl | `ldap.impl.HpcLdapAuthenticationProxyImpl` | modified | Constructor drops `username`/`password` (10 → 8). The setter validates the values and puts them in `environment`. Service lookups throw until it is set; the guard also covers `authenticate`, through `getFullyDistinguishedName` (research D6) |
| hpc-server/hpc-integration-impl | `hpc-integration-beans-configuration.xml` | modified | `hpcLdapAuthenticationProxy` loses the `${hpc.integration.ldap.username}`/`${...password}` arguments |
| hpc-server/hpc-integration-impl | `HpcLdapAuthenticationProxyImplTest` | new | `setServiceAccountCredentials` rejects empty values naming the argument, never the value; `getUserFirstLastName`, `getDistinguishedName` and `getNihSac` throw before it is called, without contacting LDAP (research D6) |
| hpc-server/hpc-dao-api | `HpcOracleConnectionDAO` | new | `void connect(String username, String password, String encryptionKey) throws HpcException` |
| hpc-server/hpc-dao-impl | `oracle.impl.HpcOracleConnectionDAOImpl` | new | `synchronized`, one non-empty attempt. Validates the input, calls `encryptor.setKey`, tests a connection using the registered JDBC driver directly outside the pool, then calls `dataSource.applyCredentials` only after the test succeeds. Empty arguments are rejected before the one-time attempt is consumed; after non-empty arguments pass validation, a key or connection failure consumes it and a retry requires restart. `Connection.isValid(30)` is bounded by a daemon thread and the call uses `oracle.net.CONNECT_TIMEOUT` and `oracle.net.OUTBOUND_CONNECT_TIMEOUT` of 30 seconds; this avoids tying up dbcp2's pool-initialization lock if a driver stalls, while bounding the abandoned socket attempt. On timeout, the thread is interrupted and abandoned and `connect` fails closed (`DATABASE_ERROR`/`ORACLE` "Timed out after 30 seconds connecting to the Oracle DB with the credentials from the secrets store"). A blocked-driver regression test checks that `pool.close()` returns before the blocked connection is released. On direct-connection failure after `setKey` (including a runtime exception), `dataSource.revokeCredentials()` and `encryptor.clearKey()` remove the credentials and key, so the pool and encryptor stay fail-closed. Errors: `SPRING_CONFIGURATION_ERROR` (bad key length) or cause-free `DATABASE_ERROR`/`ORACLE`; SQL state, vendor error code and exception class chain are logged through shared `HpcSqlExceptionDiagnostics` (hpc-common, HPCDATAMGM-2256), never the driver message |
| hpc-server/hpc-dao-impl | `oracle.impl.HpcOracleDataSource` | new | `extends BasicDataSource`. `getConnection()`/`getConnection(u, p)` throw `SQLException` until the package-private `applyCredentials(username, password)` has run (fail-closed guard, TN-007). Pool `connectionProperties` set `oracle.net.CONNECT_TIMEOUT=30000` and `oracle.net.OUTBOUND_CONNECT_TIMEOUT=30000`, bounding connect and Oracle Net login for pooled connections as well as startup validation. `revokeCredentials()` clears credentials again on startup validation failure |
| hpc-server/hpc-dao-impl | `oracle.impl.HpcEncryptor` | modified | No-argument constructor plus the package-private `setKey(String)`, which builds the same AES ciphers from `key.getBytes()`. `volatile` ciphers, each read once per call. Package-private `clearKey()` for a failed startup. `encrypt`/`decrypt` throw `IllegalStateException` before the key is set or after it is cleared, otherwise unchanged (research D4) |
| hpc-server/hpc-dao-impl | `oracle.impl.HpcDataManagementConfigurationDAOImpl` | modified | Remove the unused private `dbConnect()`. Its check moves into `connect` |
| hpc-server/hpc-dao-impl | `hpc-dao-impl-beans-configuration.xml` | modified | `hpcOracleDataSource` class → `HpcOracleDataSource`, without `username`/`password`. `hpcOracleEncryptor` without `constructor-arg`. `hpcDataManagementConfigurationDAO` without `init-method`. + `hpcOracleConnectionDAO` |
| hpc-server/hpc-dao-impl | `HpcOracleConnectionDAOImplTest`, `HpcEncryptorTest`, `HpcOracleDataSourceTest` | new | Connect order (set key, validate and close a direct driver connection, then apply pool credentials); bad key length → error without the value; failed connection or unchecked driver failure → cause-free `DATABASE_ERROR` without driver text, credentials revoked and key cleared; bounded connection test with a blocking driver verifies `pool.close()` returns while the direct connection remains blocked; second call rejected, also after a failure, with a restart message; `clearKey` closes the encryptor again; data source guard before and after; the encryptor round-trips and decrypts a value encrypted by the old constructor-keyed form (same bytes); use before `setKey` → `IllegalStateException` |
| hpc-server/hpc-app-service-impl | `service.impl.HpcSecretsLoader` | new | `@Autowired` `HpcSecretsProxy`, `HpcOracleConnectionDAO`, `HpcLdapAuthenticationProxy`. `load()`: read the 3 secrets, check that the JWT key signs and parses an HS256 test token through the same jjwt `String` overloads (`SPRING_CONFIGURATION_ERROR` without the key or the jjwt exception otherwise), then apply Oracle, LDAP and JWT; once only; info log without values. Package-private `getJwtSigningKey()` (research D1, D7) |
| hpc-server/hpc-app-service-impl | `service.impl.HpcSecurityServiceImpl` | modified | Remove the `@Value` `authenticationTokenSignatureKey`. `@Autowired HpcSecretsLoader`. Sign and parse with `getJwtSigningKey()` through the same jjwt `String` overloads |
| hpc-server/hpc-app-service-impl | `hpc-app-service-beans-configuration.xml` | modified | + `hpcSecretsLoader` (first, `init-method="load"`). + `depends-on="hpcSecretsLoader"` on `hpcSystemAccountLocator`, `hpcDataManagementConfigurationLocator` and `hpcQueryConfigurationLocator` |
| hpc-server/hpc-app-service-impl | `HpcSecretsLoaderTest` | new | The field lists requested per system; all 3 read before any apply (a `JWT` error → no `connect`, no LDAP set); Oracle failure → LDAP not set; values passed verbatim; second `load` rejected; no value in the log or messages |
| hpc-server/hpc-app-service-impl | `HpcSecurityServiceImplTest` | new | A token created with the key from `getJwtSigningKey()` validates; a token built with jjwt `signWith(HS256, sameKeyString)` (pre-change form) validates; a token signed with another key is rejected (research D7, SC-002) |
| hpc-server/hpc-app-service-impl | `HpcSystemAccountLocatorTest` | modified | Regression: `reload()` never requests `ORACLE`, `LDAP` or `JWT` (FR-016) |
| hpc-server/hpc-scheduler | `hpc-scheduler-beans-configuration.xml` | modified | `hpcScheduledTasks` + `depends-on="hpcSecretsLoader"` (ordering only) |
| hpc-server/hpc-scheduler-migration | `hpc-scheduler-migration-beans-configuration.xml` | modified | `hpcMigrationScheduledTasks` + `depends-on="hpcSecretsLoader"` (ordering only) |
| hpc-server | 3 properties files | modified | Remove the 6 keys (Configuration & Deployment) |
| hpc-server/hpc-ws-rs-test | `hpc-ws-rs-test-mock.xml` | modified | `hpcOracleEncryptor` without argument; `hpcLdapAuthenticationProxy` with the 8-argument form; `hpcSecretsLoader` defined as a Mockito mock (`type="java.lang.Class"`) so the REST test context starts without the secrets store, plus a Mockito `hpcOracleConnectionDAO`, because Spring still injects the mock's inherited `@Autowired` fields |
| utils | `secrets-rollout/hpc_secrets_preflight.py` | new | Pre-deployment check per host (quickstart § 2): requires the three distinct deployed property files via `--api-properties`, `--scheduler-properties` and `--migration-properties`, with each expected WAR filename; JVM system property and environment overrides of the checked keys (names only); that its AWS CLI resolves Tomcat's AWS identity (the CLI runs with Tomcat's exact environment from `/proc/<pid>/environ`, never printed; same real and effective uid; no `aws.*` or `user.home` system property in Tomcat; property names taken only from options that start with `-D`, with JVM quoting); the secrets prefix and region (`--require-region-key`: the external file must already set `hpc.integration.secrets.region`) of each app, and a keyed digest (HMAC-SHA256 with a rollout key from an owner-only `--rollout-key-file`, or entered without echo, first 16 hex digits) of each moved value per previous-release app and existing secret. PASS (0) or STOP (1); prints no value. Reuses `hpc_secrets_common.read_secret` (HPCDATAMGM-2256) |
| utils | `secrets-rollout/hpc_secrets_cleanup.py` | new | Gated cleanup (quickstart § 4): `backup` copies the external file as a new 0600 file (`O_EXCL`, explicit `fchmod`, verified) into an owner-only 0700 directory it creates or verifies (real directory, owned by the user); `check` parses the external file with `hpc_java_properties` and stops if it still sets one of the 6 keys or `hpc.service.systemAccount.aws.region` (decoded names, so escapes and continuations can't hide one), printing names only |
| utils | `secrets-rollout/hpc_java_properties.py` | new | Reads a properties file as `java.util.Properties.load` does (ISO-8859-1, comments, continuations, separators, escapes), so the check sees the values Spring loads |
| utils | `secrets-rollout/tests/test_hpc_secrets_preflight.py`, `test_hpc_secrets_cleanup.py`, `test_hpc_java_properties.py` | new | Fake `/proc` and fake `aws`: overrides by each source, an AWS identity that may differ (real or effective uid, `aws.*`/`user.home` property), the AWS CLI run with Tomcat's environment (only Tomcat's environment names the fake CLI's state), `-D` inside a value or a quoted value (not reported), unmatched quote, rollout key file (mode, symlink, not a regular file, lines), distinct named properties files (including duplicate hard links), `--require-region-key`, cleanup backup modes (permissive umask, group-readable source, unprotected or symlinked directory) and exact prefix/region checks, escaped or continued keys, unreadable process, `--pid` of another Tomcat, options files (no option text printed), rollout key that can't be hidden, prefix/region mismatch, missing/empty/blank/placeholder values, app or secret mismatch, invalid or unreadable secret, new-release app without a secret, short rollout key; no value or key in the output. Parser cases (including surrogate pairs and lone surrogates) cross-checked with `java.util.Properties` when a JDK is available |
| hpc-server | `.github/copilot-instructions.md` | modified | Database/Spring sections: Oracle credentials and encryption key from `<prefix>/ORACLE` applied by `HpcSecretsLoader` → `HpcOracleConnectionDAO`; LDAP from `<prefix>/LDAP`; JWT from `<prefix>/JWT`; new init-time DB readers must `depends-on="hpcSecretsLoader"` |

**Startup ordering** (research D2): the only beans that read the DB at init are the 3 locators and
the 2 scheduler task beans. All of them get `depends-on` on the loader, and `dbConnect` is removed.
`@Scheduled` jobs and CXF requests start only after the context has refreshed. The fail-closed guard
turns any unforeseen earlier access into a startup failure, never a connection with missing
credentials.

### API Design

N/A – no endpoint, request or response change. `HpcIntegratedSystem` gains `JWT`, an additive value
that is visible in the system-account DTOs only as an allowed value. Existing tokens remain valid
(D7).

### User Interface Design

N/A – no UI change.

### System Integration

- **AWS Secrets Manager**: the existing `hpcSecretsProxy` bean gains `getSecret(system, fields)`.
  The secret names are `<prefix>/ORACLE`, `<prefix>/LDAP` and `<prefix>/JWT`; see
  [contracts/secret-format.md](./contracts/secret-format.md). The read identity and region are
  unchanged (TN-002).
- **LDAP**: `HpcLdapAuthenticationProxy.setServiceAccountCredentials` receives the service account
  credentials. It makes no startup bind (D6).
- **Oracle**: the new `HpcOracleConnectionDAO` applies the credentials and the encryption key.
- No `HpcDataTransferType` registration and no scheduler task logic change.
- Contracts: [contracts/secrets-proxy.md](./contracts/secrets-proxy.md).

### Database Design

#### Database Objects

N/A – no schema change. Encrypted columns are untouched, and the same key bytes are used.

#### Stored Programs

N/A – none.

#### Migration Scripts

N/A – no schema change and no re-encryption.

### Failure Handling & Recovery

- **Startup failures**: any failure stops the Spring context in `hpcSecretsLoader.load()`,
  before any locator, scheduler task or request runs (FR-010, FR-011). The failures are:
  - a missing, unreadable or malformed `ORACLE`, `LDAP` or `JWT` secret, or an unreachable store;
  - a bad Oracle key length;
  - an Oracle login failure.

  The error names the system, the secret and the field, with no values. The WAR fails to deploy.
- **Read before apply**: a bad `JWT` or `LDAP` secret fails before the Oracle pool opens.
- **Unforeseen early access**: the guard throws, so startup fails loudly rather than running with
  placeholders.
- **Unreachable Oracle DB**: the test connection times out after 30 seconds and the startup fails
  with its own message, instead of blocking the deployment.
- **Wrong but well-formed values**: an Oracle password fails at startup (test connection). An LDAP
  password fails at lookup time, as today. A JWT key rejects old tokens, and an Oracle key leaves the
  features that use encrypted values failing (decrypt errors logged, D8). Both are prevented by the
  copy check (quickstart § 2).
- **Runtime**: no reload path re-reads these secrets (FR-016). A changed value needs a restart of the
  3 apps.
- **Rollback**: redeploy the previous release with the 6 properties and the old region property name
  restored. The secrets can stay.

### Security

- **Authorization**: unchanged; no new endpoint. The secrets are read only by the app identity,
  limited to `<prefix>/*`.
- **Secrets handling**: the 6 plain-text values are removed from the repository's properties files
  and must be deleted from the deployed and external files. Values are used in memory only.
  - Never logged, and never put in messages.
  - Unexpected field names are not echoed.
  - The JDBC driver text is not echoed or logged on a connection failure, since it may contain the
    username; only the SQL state and vendor error code (of the driver's `SQLException`, under any
    pool wrapper) and the exception class chain are logged.
  - `HpcSystemSecret` and `HpcIntegratedSystemAccount` are never logged (`-Xts` `toString()`).
  - The JWT key getter is package-private.
  - Tests assert that no value appears in messages.
- **Input validation**: the secret structure is strictly validated per system; the field lists and
  the connect/setter arguments are validated.
- **Dependencies**: none added or changed.

### Configuration & Deployment

- **Properties** (all 3 files, plus each host's external `conf/hpc-server/hpc-server.properties`;
  details in [contracts/properties-changes.md](./contracts/properties-changes.md)):
  - Remove `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.dao.oracle.encryptor.key`,
    `hpc.integration.ldap.username`, `hpc.integration.ldap.password` and
    `hpc.service.security.authenticationTokenSignatureKey`.
  - Rename `hpc.service.systemAccount.aws.region` to `hpc.integration.secrets.region` (same value;
    read only by `hpcSecretsProxy` in the integration layer).
  - No other property is added. The Oracle and LDAP non-secret settings and the HPCDATAMGM-2256
    prefix are kept.
- **Spring wiring**: `hpcOracleDataSource` → `HpcOracleDataSource` without credentials;
  `hpcOracleEncryptor` without an argument; + `hpcOracleConnectionDAO`; `hpcDataManagementConfigurationDAO`
  without `dbConnect`; `hpcLdapAuthenticationProxy` 10 → 8 arguments; + `hpcSecretsLoader`;
  `depends-on` on the 3 locators and the 2 scheduler task beans.
- **Deployment order**, per environment:
  1. HPCDATAMGM-2256 is in place (read identity and prefix).
  2. Pre-deployment check on each host with `utils/secrets-rollout/hpc_secrets_preflight.py`: no JVM
     system property or environment variable overrides the checked keys; every app uses the
     prefix and region; the JWT key and the Oracle key are identical across the 3 apps (Jira OI 1);
     the tool's AWS CLI resolves the same AWS identity as Tomcat's AWS SDK;
     pass the three distinct deployed properties files as `--api-properties`,
     `--scheduler-properties` and `--migration-properties`;
     every secret value (also the Oracle and LDAP usernames and passwords) has the same keyed digest
     (HMAC-SHA256 with a per-rollout key, so no plain hash of a password is printed) across the 3
     apps, every host sharing the prefix and any existing prefix secret. Stop on any mismatch;
     never overwrite an existing secret.
  3. Create `<prefix>/ORACLE`, `<prefix>/LDAP` and `<prefix>/JWT` with
     `utils/secrets-rollout/hpc_secret_provision.py`, copying the exact values (Jira OI 2), then
     rerun step 2 as the gate. The tool validates AES/JWT key formats. If read-back fails for a
     secret created by this run, it records the ARN and version from the successful create response
     in an owner-only receipt under the operator's home directory. Only with that receipt and its
     reported version, after granting temporary `secretsmanager:PutSecretValue` and
     `secretsmanager:UpdateSecretVersionStage` scoped to that secret's ARN, can repair proceed. It
     checks the receipt's secret name, region, ARN and version against the current secret before and
     after prompting, writes a uniquely staged version through an owner-only temporary file, and
     promotes it only from the expected current version. It verifies read-back, removes the temporary
     stage and receipt, and reports if stage cleanup needs operator attention. Never use repair on a
     pre-existing secret.
  4. Add `hpc.integration.secrets.region` (same value as `hpc.service.systemAccount.aws.region`) to
     each host's external file and rerun step 2 with `--require-region-key`. Keep the 6 properties and the old region key: the
     previous release still reads them, and this release ignores them.
  5. Deploy the API, the scheduler and scheduler-migration.
  6. Verify Oracle, LDAP login, an old and a new token, and encrypted data (Jira OI 4;
     [quickstart.md](./quickstart.md)).
  7. Gated cleanup (Jira OI 3): once all 3 apps on every host that uses the external file run this
     release and a rollback is no longer planned, back up the external file with
     `utils/secrets-rollout/hpc_secrets_cleanup.py backup` (0600 copy in an owner-only directory),
     remove the 6 properties and `hpc.service.systemAccount.aws.region` from it, and verify with
     `hpc_secrets_cleanup.py check --prefix <prefix> --region <region>` (parses the file as Java
     properties and verifies the external prefix and region). Rollback before this step needs no
     property change; after it, restore the backup first.

  Until step 7 is done, don't rotate the Oracle or LDAP password: the previous release, and a
  rollback, still read them from the properties, so a password changed only in the secret leaves
  those apps with rejected credentials. If one must change, update the secret and the property in
  every external file that uses the prefix together, then restart all 3 apps on every affected host.
  The JWT signing key and the Oracle encryption key never change: a different key rejects the
  issued tokens or can't decrypt the stored values.

  Environments that share a prefix (DEV1 and DEV2) share the secrets, so step 3 is done once per
  prefix.
- **Documentation**: update the Admin Guide (secrets setup, the `key` field and the fields required
  per system, the copy mapping, the removed properties).

## Complexity Tracking

None – there are no constitution violations or Tech Note deviations. The scheduler XML
`depends-on="hpcSecretsLoader"` is an ordering declaration only (Constitution Check I).
