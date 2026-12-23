---

description: "Task list for HPCDATAMGM-2257 implementation"
---

# Tasks: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store

**Jira**: [HPCDATAMGM-2257](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2257)

**Input**: Design documents from `specs/HPCDATAMGM-2257/`

**Prerequisites**: plan.md, spec.md, research.md (D1–D9), data-model.md, contracts/ (secrets-proxy.md, secret-format.md, properties-changes.md), quickstart.md

**Tests**: Constitution Principle V. JUnit 5 + Mockito unit tests are REQUIRED for the new and changed
service, DAO and integration logic (plan § Detailed Design). No Postman change: there is no endpoint
change. Live Oracle, LDAP and token behavior is checked by the DEV validation in quickstart.md.

**Organization**: Tasks are grouped by user story so that each story can be implemented and tested
on its own.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- `<srv>` = `src/hpc-server`

## Conventions for every Java task

- Follow `src/hpc-server/.github/copilot-instructions.md`: file header, class Javadoc with `@author`,
  complete Javadoc on every handwritten method (`@param`, `@return`, `@throws`), banner sections
  (Constants → Instance members → Constructors → … → Helper Methods), `//` comment above each field,
  `@Autowired` private fields, `HpcException(message, HpcErrorType.X)`.
- Never log or put into a message a secret value, an `HpcSystemSecret`, an
  `HpcIntegratedSystemAccount`, an unexpected field name or a JDBC driver/SDK message (research D5,
  plan § Security).
- Match each file's existing indentation; pom/XML edits keep the file's line endings.

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Branch prerequisites

- [X] T001 Confirm branch `features/HPCDATAMGM-2257` is based on `releases/3.33.0` and contains the HPCDATAMGM-2256 secrets access (`<srv>/hpc-integration-api/src/main/java/gov/nih/nci/hpc/integration/HpcSecretsProxy.java` and `<srv>/hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImpl.java` exist), and that `cd src/hpc-server && mvn -B -DskipTests install` succeeds before any change

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain types and the generic secret read that every story uses

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [X] T002 [P] Add the `JWT` value to the `HpcIntegratedSystem` enum in `<srv>/hpc-domain-types/src/main/resources/schema/HpcUserTypes.xsd` (additive, data-model.md `HpcIntegratedSystem.JWT`; TN-005, FR-006)
- [X] T003 [P] Add the `HpcSecretField` enum and the `HpcSystemSecret` complex type to `<srv>/hpc-domain-model/src/main/resources/schema/HpcUser.xsd`, following the existing enum/type declarations in that file: enum values per data-model.md `HpcSecretField` (`value()` is the JSON key); fields per data-model.md `HpcSystemSecret.integratedSystem` (required, type `HpcIntegratedSystem`), `HpcSystemSecret.username`, `HpcSystemSecret.password` and `HpcSystemSecret.key` (all `minOccurs="0"`) (research D5)
- [X] T004 Add `HpcSystemSecret getSecret(HpcIntegratedSystem system, List<HpcSecretField> fields) throws HpcException` with full Javadoc to `<srv>/hpc-integration-api/src/main/java/gov/nih/nci/hpc/integration/HpcSecretsProxy.java` (contracts/secrets-proxy.md § `HpcSecretsProxy`)
- [X] T005 Implement `getSecret` in `<srv>/hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImpl.java`: take the JSON key names from `HpcSecretField.value()` (`username`, `password`, `key`) instead of per-field string constants; refactor into one private read-and-parse helper taking the secret name and field list, enforcing the Validation rules of data-model.md § Standard secret format for `ORACLE.username`, `ORACLE.password`, `ORACLE.key`, `LDAP.username`, `LDAP.password`, `JWT.key`, `TRINO.username`, `TRINO.password`, `AWS.username` and `AWS.password` (exact field set, missing/empty/non-string field named, extra fields counted not named with the message "has N unexpected key(s); only the keys … are allowed", values verbatim); return a new `HpcSystemSecret`, filling data-model.md `HpcSystemSecret.integratedSystem` (always), `HpcSystemSecret.username`, `HpcSystemSecret.password` and `HpcSystemSecret.key` per their Rule (requested fields only, others null); validate `system` and `fields` (non-null, non-empty, no duplicates → `INVALID_REQUEST_INPUT`, store not read); make both `getSystemAccountCredentials` overloads delegate with `[USERNAME, PASSWORD]` so AWS/Trino results and messages are unchanged (FR-007, FR-008, FR-012, FR-015)
- [X] T006 Extend `<srv>/hpc-integration-impl/src/test/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImplTest.java` per plan § Detailed Design: `ORACLE` with 3 fields, `JWT` with `key` only, `LDAP` with `key` rejected, `JWT` with `username` rejected, AWS/Trino with `key` rejected, empty `key`, an extra field named like a value not echoed, invalid field lists (null, empty, duplicate) rejected without a store read; existing 2256 cases unchanged and passing

**Checkpoint**: `cd src/hpc-server && mvn -B -pl hpc-integration-impl -am package -Dtest=HpcSecretsProxyImplTest -Dsurefire.failIfNoSpecifiedTests=false` passes and `mvn -B -DskipTests install` succeeds

---

## Phase 3: User Story 1 - Apps get Oracle and LDAP credentials and the JWT and Oracle encryption keys only from the secrets store (Priority: P1) 🎯 MVP

**Goal**: All 3 apps read `<prefix>/ORACLE`, `<prefix>/LDAP` and `<prefix>/JWT` once at startup,
apply them before any DB access, and no longer have the 6 properties (Jira AC 1, 2, 5, 7; FR-001–FR-008,
FR-010, FR-013, FR-014, FR-016).

**Independent Test**: quickstart.md § 1 unit tests and leftover `git grep` print nothing; on DEV1 with
the 3 secrets provisioned and the 6 properties removed, quickstart.md § 5 scenarios 1, 3, 5, 6, 7 and 8 pass.

### DAO layer (Oracle connection, data source, encryptor)

- [X] T007 [P] [US1] Create the `HpcOracleConnectionDAO` interface with `void connect(String username, String password, String encryptionKey) throws HpcException` and full Javadoc in `<srv>/hpc-dao-api/src/main/java/gov/nih/nci/hpc/dao/HpcOracleConnectionDAO.java`, mirroring `HpcTrinoConnectionDAO.java` (contracts/secrets-proxy.md § `HpcOracleConnectionDAO`)
- [X] T008 [P] [US1] Create `HpcOracleDataSource extends org.apache.commons.dbcp2.BasicDataSource` in `<srv>/hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/HpcOracleDataSource.java`: `getConnection()` and `getConnection(String, String)` throw `SQLException("Oracle credentials have not been applied")` until the package-private `applyCredentials(username, password)` has set the username/password and a `volatile` applied flag (contracts/secrets-proxy.md § `HpcOracleDataSource`; data-model.md § Startup state; TN-007)
- [X] T009 [P] [US1] Change `<srv>/hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/HpcEncryptor.java`: replace the key constructor with a no-argument constructor ("Constructor for Spring Dependency Injection.") plus package-private `setKey(String key) throws HpcException` that builds the same `Cipher.getInstance("AES")` ciphers from `new SecretKeySpec(key.getBytes(), "AES")`; make the cipher fields `volatile`; `encrypt`/`decrypt` throw `IllegalStateException("Oracle encryption key has not been applied")` (outside their existing try) when no key is set, otherwise unchanged (research D4; data-model.md § Standard secret format `ORACLE.key`)
- [X] T010 [US1] Create `HpcOracleConnectionDAOImpl implements HpcOracleConnectionDAO` in `<srv>/hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/HpcOracleConnectionDAOImpl.java`, modeled on `trino/impl/HpcTrinoConnectionDAOImpl.java`: `@Autowired` `HpcOracleDataSource` (`@Qualifier("hpcOracleDataSource")`) and `HpcEncryptor`; `synchronized connect`: empty arguments → `INVALID_REQUEST_INPUT` before consuming the one-time attempt; after non-empty arguments validate, second call → `UNEXPECTED_ERROR` even after a failed key or connection check; set the key, then open one connection directly through the registered JDBC driver outside the pool, validate with `isValid(30)` and close, then apply credentials to the pool only after validation succeeds; bound the test with a daemon thread and 30-second Oracle Net connect timeouts; on direct-connection failure → `DATABASE_ERROR`/`HpcIntegratedSystem.ORACLE` "Failed to connect to the Oracle DB with the credentials from the secrets store" without driver text and clear the key (depends on T007–T009; research D3)
- [X] T011 [US1] Remove the private `dbConnect()` method (and any now-unused imports) from `<srv>/hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/HpcDataManagementConfigurationDAOImpl.java`; its connection check moves into `HpcOracleConnectionDAOImpl.connect` (research D2)
- [X] T012 [US1] Update `<srv>/hpc-dao-impl/src/main/resources/META-INF/spring/hpc-dao-impl-beans-configuration.xml` per contracts/properties-changes.md § Spring beans: `hpcOracleDataSource` class → `gov.nih.nci.hpc.dao.oracle.impl.HpcOracleDataSource` without `username`/`password` (keep `driverClassName`, `url`, `maxTotal`, `destroy-method="close"`); `hpcOracleEncryptor` without `constructor-arg`; `hpcDataManagementConfigurationDAO` without `init-method="dbConnect"`; add bean `hpcOracleConnectionDAO` (`HpcOracleConnectionDAOImpl`) (depends on T008–T011)

### Integration layer (LDAP service account)

- [X] T013 [P] [US1] Add `void setServiceAccountCredentials(String username, String password) throws HpcException` with full Javadoc to `<srv>/hpc-integration-api/src/main/java/gov/nih/nci/hpc/integration/HpcLdapAuthenticationProxy.java` (contracts/secrets-proxy.md § `HpcLdapAuthenticationProxy`)
- [X] T014 [US1] Change `<srv>/hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/ldap/impl/HpcLdapAuthenticationProxyImpl.java`: drop the `username`/`password` constructor parameters (10 → 8) and their `SECURITY_PRINCIPAL`/`SECURITY_CREDENTIALS` setup; implement `setServiceAccountCredentials` (empty argument → `INVALID_REQUEST_INPUT` naming it; set both in the JNDI `environment`; no bind); `getUserFirstLastName`, `getDistinguishedName` and `getNihSac` throw `UNEXPECTED_ERROR` "LDAP service account credentials have not been applied" until set; `authenticate` unchanged (depends on T013; research D6)
- [X] T015 [US1] Remove the `${hpc.integration.ldap.username}` and `${hpc.integration.ldap.password}` `constructor-arg`s from `hpcLdapAuthenticationProxy` in `<srv>/hpc-integration-impl/src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml` and re-index the remaining 8 arguments to match the new constructor (depends on T014)

### App layer (startup loader, JWT)

- [X] T016 [US1] Create `HpcSecretsLoader` in `<srv>/hpc-app-service-impl/src/main/java/gov/nih/nci/hpc/service/impl/HpcSecretsLoader.java`: `@Autowired` `HpcSecretsProxy`, `HpcOracleConnectionDAO`, `HpcLdapAuthenticationProxy`; `load()` reads `getSecret(ORACLE, [USERNAME, PASSWORD, KEY])`, `getSecret(LDAP, [USERNAME, PASSWORD])`, `getSecret(JWT, [KEY])` (all before applying any), then `oracleConnectionDAO.connect(...)`, then `ldapAuthenticationProxy.setServiceAccountCredentials(...)`, then keeps the JWT key; second call → `UNEXPECTED_ERROR`; info log "Startup secrets applied: ORACLE, LDAP, JWT" with no values; package-private `getJwtSigningKey()`; no reload method (contracts/secrets-proxy.md § `HpcSecretsLoader`; data-model.md `ORACLE.username`, `ORACLE.password`, `ORACLE.key`; `LDAP.username`, `LDAP.password`; `JWT.key`; research D1, D7; FR-016) (depends on T005, T007, T013)
- [X] T017 [US1] Change `<srv>/hpc-app-service-impl/src/main/java/gov/nih/nci/hpc/service/impl/HpcSecurityServiceImpl.java`: remove the `@Value("${hpc.service.security.authenticationTokenSignatureKey}")` field; `@Autowired private HpcSecretsLoader secretsLoader = null;`; sign (`signWith(SignatureAlgorithm.HS256, …)`) and parse (`setSigningKey(…)`) with `secretsLoader.getJwtSigningKey()` through the same jjwt `String` overloads (depends on T016; research D7)
- [X] T018 [US1] Update `<srv>/hpc-app-service-impl/src/main/resources/META-INF/spring/hpc-app-service-beans-configuration.xml`: declare bean `hpcSecretsLoader` (`HpcSecretsLoader`, `init-method="load"`) first; add `depends-on="hpcSecretsLoader"` to `hpcSystemAccountLocator`, `hpcDataManagementConfigurationLocator` and `hpcQueryConfigurationLocator` (depends on T016; research D2)
- [X] T019 [P] [US1] Add `depends-on="hpcSecretsLoader"` to the `hpcScheduledTasks` bean in `<srv>/hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler-beans-configuration.xml` (ordering only; plan § Complexity Tracking)
- [X] T020 [P] [US1] Add `depends-on="hpcSecretsLoader"` to the `hpcMigrationScheduledTasks` bean in `<srv>/hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration-beans-configuration.xml` (ordering only)

### Configuration

- [X] T021 [P] [US1] Remove `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.dao.oracle.encryptor.key`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password` and `hpc.service.security.authenticationTokenSignatureKey` from `<srv>/hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties`, `<srv>/hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties` and `<srv>/hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`; keep every non-secret Oracle/LDAP setting (contracts/properties-changes.md § Properties; FR-014, TN-001); rename `hpc.service.systemAccount.aws.region` to `hpc.integration.secrets.region` in the 3 files and in the `hpcSecretsProxy` bean of `<srv>/hpc-integration-impl/src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml` (read only by the integration layer)
- [X] T022 [P] [US1] Update `<srv>/hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-mock.xml`: `hpcOracleEncryptor` without argument; `hpcLdapAuthenticationProxy` with the 8-argument form (research D9); Mockito mocks `hpcSecretsLoader` and `hpcOracleConnectionDAO` (contracts/properties-changes.md)

### Tests for User Story 1 (REQUIRED - Constitution V)

- [X] T023 [P] [US1] Create `<srv>/hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcOracleConnectionDAOImplTest.java` (Mockito, modeled on `trino/impl/HpcTrinoConnectionDAOImplTest.java`): success path sets the key, validates and closes one direct driver connection, then applies pool credentials (`InOrder`); empty arguments rejected naming the argument
- [X] T024 [P] [US1] Create `<srv>/hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcEncryptorTest.java`: after `setKey` with a 16-byte key, `encrypt`/`decrypt` round-trips a string; `encrypt`/`decrypt` before `setKey` → `IllegalStateException` (fail-closed guard, TN-007)
- [X] T025 [P] [US1] Create `<srv>/hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSecretsLoaderTest.java`: requests exactly the field lists per system (data-model.md § Standard secret format `ORACLE`, `LDAP`, `JWT` required fields); passes the values verbatim to `connect` and `setServiceAccountCredentials`; `getJwtSigningKey()` returns the `JWT` `key` verbatim
- [X] T026 [P] [US1] Create `<srv>/hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSecurityServiceImplTest.java` (Mockito, mocked `HpcSecretsLoader`): a token created by the service with the key from `getJwtSigningKey()` validates; a token built directly with jjwt `signWith(SignatureAlgorithm.HS256, sameKeyString)` (the pre-change form) validates (SC-002, Jira AC 3); a token signed with a different key is rejected (Constitution V; research D7)
- [X] T027 [P] [US1] Add a regression case to `<srv>/hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSystemAccountLocatorTest.java`: `reload()` never calls `HpcSecretsProxy` with `ORACLE`, `LDAP` or `JWT` (FR-016)
- [X] T028 [P] [US1] Create `<srv>/hpc-integration-impl/src/test/java/gov/nih/nci/hpc/integration/ldap/impl/HpcLdapAuthenticationProxyImplTest.java`: `setServiceAccountCredentials` with an empty username or password → `INVALID_REQUEST_INPUT` whose message names the argument, never the value; before it is called, `getUserFirstLastName`, `getDistinguishedName` and `getNihSac` throw `UNEXPECTED_ERROR` without contacting LDAP (research D6)

**Checkpoint**: quickstart.md § 1 unit tests pass, `mvn -B clean install` succeeds, the leftover `git grep` prints nothing; DEV1 scenarios 1, 3, 5, 6, 7, 8 pass

---

## Phase 4: User Story 2 - Existing tokens and encrypted data keep working after the move (Priority: P2)

**Goal**: Tokens issued and values encrypted before the deployment keep working, because the same key
strings are used verbatim (Jira AC 3, AC 4; FR-009).

**Independent Test**: HpcEncryptorTest key-equivalence case passes; on DEV1 quickstart.md § 2
pre-deployment hash check passes and § 5 scenarios 2 and 4 pass.

### Tests for User Story 2 (REQUIRED - Constitution V)

- [X] T029 [US2] Add a key-equivalence case to `<srv>/hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcEncryptorTest.java`: a value encrypted with a cipher built exactly as the pre-change constructor did (`Cipher.getInstance("AES")`, `new SecretKeySpec(key.getBytes(), "AES")`) decrypts with an `HpcEncryptor` keyed by `setKey(key)`, and vice versa (research D4; SC-003) (depends on T024)

### Operational verification for User Story 2

- [X] T030 [US2] On DEV1 before deploying, run quickstart.md § 2 (the JWT key and the Oracle key hash identically across the 3 apps, Jira OI 1), provision `DEV/ORACLE`, `DEV/LDAP` and `DEV/JWT` by copying the current values exactly (quickstart.md § 3, contracts/secret-format.md), and save `OLD_TOKEN` (quickstart.md § 4)
- [X] T031 [US2] After deploying to DEV1, run quickstart.md § 5 scenarios 2 (`OLD_TOKEN` accepted) and 4 (pre-existing encrypted values decrypt in all 3 apps; no "Failed to decrypt" in the logs) (depends on T030 and Phase 3)

**Checkpoint**: Old tokens and pre-existing encrypted data verified on DEV1

---

## Phase 5: User Story 3 - Apps refuse to start without valid secrets and fail clearly (Priority: P2)

**Goal**: Any secret, key or Oracle login problem stops the app before any DB read, scheduled task or
request, with an error that names the system, secret and field but never a value (Jira AC 6; FR-010,
FR-011, FR-012; TN-007).

**Independent Test**: The failure unit tests below pass; on an isolated prefix quickstart.md § 5
scenarios 9 and 10 pass.

### Tests for User Story 3 (REQUIRED - Constitution V)

- [X] T032 [P] [US3] Add failure cases to `<srv>/hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcOracleConnectionDAOImplTest.java`: bad key length → `SPRING_CONFIGURATION_ERROR` without the key; connection failure → `DATABASE_ERROR`/`ORACLE` whose message has no driver text or username; second `connect` → `UNEXPECTED_ERROR` (depends on T023)
- [X] T033 [P] [US3] Create `<srv>/hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcOracleDataSourceTest.java`: `getConnection()` and `getConnection(u, p)` throw `SQLException` before `applyCredentials`; after it, `getConnection()` delegates to the pool (fail-closed guard, TN-007)
- [X] T034 [P] [US3] Add failure cases to `<srv>/hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSecretsLoaderTest.java`: a `JWT` or `LDAP` read error → no `connect` and no LDAP set (read-all-before-apply); `connect` failure → LDAP not set and the exception propagates; second `load` → `UNEXPECTED_ERROR`; no secret value in any thrown message (depends on T025)

### Operational verification for User Story 3

- [X] T035 [US3] On an isolated prefix (e.g. `DEVX`, local or isolated app), run quickstart.md § 5 scenarios 9 and 10: each failure stops startup with an error naming the system/secret/field, extra fields counted not named, no values in logs, and no DB query, scheduled task or request ran; restore any changed secrets afterwards

**Checkpoint**: All failure modes stop startup cleanly and without leaking values

---

## Phase 6: Polish, Documentation & Release Readiness

**Purpose**: Cross-cutting work required before the PR is merged

- [X] T036 [P] Update `src/hpc-server/.github/copilot-instructions.md` Database and Spring sections: Oracle credentials and encryption key come from `<prefix>/ORACLE` and are applied by `HpcSecretsLoader` → `HpcOracleConnectionDAO`; LDAP from `<prefix>/LDAP`; JWT from `<prefix>/JWT`; the standard secret format's optional `key` field and `HpcSecretsProxy.getSecret(system, fields)`; any new bean that reads the DB at init must declare `depends-on="hpcSecretsLoader"`
- [X] T037 [P] Update `doc/development/HPC_Admin_Guide.docx` (spec Documentation Impact): `ORACLE`, `LDAP` and `JWT` secrets setup, the optional `key` field and the fields each system requires, copying the current values exactly (copy mapping), the pre-deployment key check and the 6 removed properties
- [X] T038 Run `cd src/hpc-server && mvn -B clean install` and the quickstart.md § 1 leftover `git grep` (must print nothing)
- [X] T039 Run the full quickstart.md validation on DEV1 (§ 5 scenarios 1–10) and record the results in the PR
- [X] T040 Confirm the deployment order from plan.md § Configuration & Deployment (2256 in place → pre-deployment check → create secrets and rerun the check → add `hpc.integration.secrets.region` next to `hpc.service.systemAccount.aws.region` in each host's external `conf/hpc-server/hpc-server.properties` → deploy the 3 apps → verify → gated cleanup of the 6 properties and the old region key once no app can run, or be rolled back to, the previous release) is recorded in the release notes for DEV2, UAT1, UAT2 and PROD, including the rollback step (redeploy the previous release; after the cleanup, restore the external file from its backup first). Recorded in the Admin Guide § Upgrade to release 3.33.0 (Oracle, LDAP and JWT secrets) instead of the user-facing release notes (user decision), and in the PR description
- [X] T041 Keep startup fail-closed after a failed `HpcOracleConnectionDAOImpl.connect`: validate the key first, then on any later failure (including a runtime exception) `revokeCredentials()` and the new package-private `HpcEncryptor.clearKey()`; the second-call message of `connect` and `HpcSecretsLoader.load` says a previous attempt succeeded or failed and to restart; `HpcEncryptor` reads each cipher once per call. Tests: `HpcOracleConnectionDAOImplTest` (runtime failure, pool-wrapped `SQLException`, retry after failure), `HpcEncryptorTest` (`clearKey`), `HpcSecretsLoaderTest` (retry after failure)
- [X] T042 Log Oracle connection failures through the shared `HpcSqlExceptionDiagnostics.describe` (hpc-common, HPCDATAMGM-2256: SQL state and vendor code of the deepest `SQLException`, class chain, never the message) instead of a private copy in `HpcOracleConnectionDAOImpl`
- [X] T043 [P] Add `utils/secrets-rollout/hpc_secrets_preflight.py` and `hpc_java_properties.py` with `tests/test_hpc_secrets_preflight.py` and `tests/test_hpc_java_properties.py` (plan.md § Detailed Design), and the preflight section of `utils/secrets-rollout/README.md`; run `python3 -m unittest discover -s utils/secrets-rollout/tests`
- [X] T044 Replace the shell and Java in quickstart.md § 2 and § 3 with the tools, order § 4 so the 6 properties and the old region key stay until the gated cleanup, update § 6 Rollback, and sync contracts/properties-changes.md, contracts/secret-format.md, spec.md Operational Impact and the Admin Guide § Upgrade to release 3.33.0; run the documented commands (with a fake `aws` and `/proc` where no host is available)
- [X] T045 Harden the preflight (PR #279 review): use the shared `SYSTEM_FIELDS` and `prompt_hidden` from `hpc_secrets_common.py` (stop instead of an echoed rollout-key prompt), stop when `--pid` was not started with `-Dcatalina.base=<catalina.base>`, report an options file by source only (never the token), and parse `\uXXXX` surrogate pairs as one character in `hpc_java_properties.py` (lone surrogates kept, digests can't fail); tests in `tests/test_hpc_secrets_preflight.py` and `tests/test_hpc_java_properties.py` (workspace under `utils/secrets-rollout/target/`); run `python3 -m unittest discover -s utils/secrets-rollout/tests`
- [X] T046 List the field set of every system (`TRINO`, `AWS`, `LDAP`, `ORACLE`, `JWT`) in `utils/secrets-rollout/README.md`; exit 2 for an invalid `--prefix` in `hpc_secrets_preflight.py` (test in `tests/test_hpc_secrets_preflight.py`); require AWS CLI v2 in quickstart.md (PR #279 review, with HPCDATAMGM-2256 T050)
- [X] T047 Stop the preflight when its AWS CLI may resolve another AWS identity than Tomcat (effective uid, `AWS_*` variables compared by name, `HOME` vs. the user's home directory, `aws.*`/`user.home` JVM system properties; replaced by Tomcat's environment and real and effective uid in T052), before the rollout key is asked for; add `--require-region-key` and use it after the region key is added (quickstart § 4, plan step 4); tests in `tests/test_hpc_secrets_preflight.py` (PR #279 review)
- [X] T048 Bound the Oracle test connection in `HpcOracleConnectionDAOImpl` (30 seconds, direct driver connection outside the pool, daemon thread, fail closed, own `DATABASE_ERROR` message); test timeout and ensure a blocked driver does not prevent pool close; update contracts/secrets-proxy.md, research.md and plan.md (PR #279 review)
- [X] T049 Add `utils/secrets-rollout/hpc_secrets_cleanup.py` (`backup`: 0600 copy in a verified owner-only directory; `check`: the removed keys parsed as Java properties, names only) with `tests/test_hpc_secrets_cleanup.py`; use it in quickstart.md § 4, plan.md step 7, the README and the Admin Guide; defer Oracle/LDAP password rotation until the cleanup and keep the JWT and encryption keys unchanged (PR #279 review)
- [X] T050 Bound the direct Oracle driver's connect (`oracle.net.CONNECT_TIMEOUT`, `oracle.net.OUTBOUND_CONNECT_TIMEOUT`, 30 s) in `HpcOracleConnectionDAOImpl`; tests `HpcOracleDataSourceTest.testRevokeCredentialsWhileDriverBlocks` and `HpcOracleConnectionDAOImplTest.testConnectBlockingDriverFailsClosed` (a driver that blocks and ignores interrupts); update plan.md, research.md and contracts/secrets-proxy.md (PR #279 review)
- [X] T051 Parse continued lines in `hpc_java_properties.py` as `java.util.Properties` does (blank and comment lines are skipped only before a logical line starts; an empty line ends a continued one); cases in `tests/test_hpc_java_properties.py`, cross-checked with Java (PR #279 review)
- [X] T052 Run the preflight's AWS CLI with Tomcat's exact environment (`/proc/<pid>/environ`, never printed; `AwsCli(environment)` in `hpc_secrets_common.py`) and require the same real and effective uid, replacing the `AWS_*`/`HOME` comparisons; read JVM options variables with JVM quoting and take a property name only from an option that starts with `-D`; add `--rollout-key-file` (owner-only regular file, shared `check_owner_only` also used by `hpc_secrets_cleanup.py`) so the rollout key is never printed; tests in `tests/test_hpc_secrets_preflight.py`; update quickstart.md § 2, plan.md, the README and the Admin Guide (PR #279 review)
- [X] T053 Validate ORACLE AES key lengths and JWT Base64 HS256 key strength in the rollout tools; permit `--repair-version` only with the protected receipt emitted from this invocation's successful create response, verify receipt name/region/ARN/version against the current secret before and after prompting, then write from an owner-only temporary file, conditionally promote and verify the version, and remove the receipt; add fake-AWS tests for concurrent rotation, missing/mismatched receipts, version change, write failure, read-back failure and redaction; document temporary `secretsmanager:PutSecretValue` and `secretsmanager:UpdateSecretVersionStage` permissions scoped to that secret ARN and revoke them after repair (PR #279 review)
- [X] T054 Require three named, distinct deployed app property files in the preflight, and require cleanup check to verify the exact external secrets prefix and region; update CLI tests, README, quickstart and Admin Guide command examples (PR #279 review)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies
- **Foundational (Phase 2)**: Depends on Setup – BLOCKS all user stories (T002/T003 → T004 → T005 → T006)
- **US1 (Phase 3)**: Depends on Foundational. Delivers the whole runtime change
- **US2 (Phase 4)**: Unit test depends on T024; DEV verification depends on US1 being deployed
- **US3 (Phase 5)**: Unit tests depend on the US1 classes and tests (T023, T025); DEV verification depends on US1
- **Polish (Phase 6)**: Depends on US1–US3

### Within User Story 1

- DAO: T007, T008, T009 (parallel) → T010 → T011 → T012
- Integration: T013 → T014 → T015 (parallel with the DAO chain)
- App: T016 (needs T005, T007, T013) → T017, T018
- T019–T022 can run any time after Phase 2; the build only passes once T012, T015, T018 and T022 are done
- Tests T023–T028 after the class each one covers

### User Story Dependencies

- **US1 (P1)**: Independent after Phase 2; it is the MVP
- **US2 (P2)**: Verifies continuity on top of US1 (no extra production code)
- **US3 (P2)**: Verifies the fail-closed behavior built in US1 (no extra production code)

### Parallel Opportunities

- T002 and T003 (different XSD modules)
- T007, T008, T009 and T013 (different modules/files)
- T019, T020, T021, T022 (different files)
- T023, T024, T025, T026, T027, T028 (different test files)
- T032, T033, T034 (different test files)
- T036 and T037

---

## Parallel Example: User Story 1

```text
# After Phase 2:
Task: "T007 Create HpcOracleConnectionDAO in hpc-dao-api/.../dao/HpcOracleConnectionDAO.java"
Task: "T008 Create HpcOracleDataSource in hpc-dao-impl/.../dao/oracle/impl/HpcOracleDataSource.java"
Task: "T009 Change HpcEncryptor in hpc-dao-impl/.../dao/oracle/impl/HpcEncryptor.java"
Task: "T013 Add setServiceAccountCredentials to hpc-integration-api/.../HpcLdapAuthenticationProxy.java"

# After the production classes exist:
Task: "T023 HpcOracleConnectionDAOImplTest"
Task: "T024 HpcEncryptorTest"
Task: "T025 HpcSecretsLoaderTest"
Task: "T026 HpcSecurityServiceImplTest"
Task: "T027 HpcSystemAccountLocatorTest regression"
Task: "T028 HpcLdapAuthenticationProxyImplTest"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phase 1 Setup and Phase 2 Foundational
2. Phase 3 User Story 1
3. **STOP and VALIDATE**: unit tests, `mvn clean install`, leftover `git grep`; provision DEV secrets and deploy to DEV1 (`/hpc-deploy`)

### Incremental Delivery

1. Setup + Foundational → generic secret read with `key` ready
2. US1 → all 3 apps start from the secrets store → DEV1 (MVP)
3. US2 → continuity proved (old tokens, old encrypted data)
4. US3 → failure modes proved
5. Polish → PR to `releases/3.33.0` → UAT

---

## Notes

- [P] tasks = different files, no dependencies
- No REST, DTO, Web, CLI, `dm_*` or Postman change; no Oracle schema change or migration script
- Never commit real secret values; quickstart.md § 3 uses placeholders only
- Commit messages use `HPCDATAMGM-2257: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store`
