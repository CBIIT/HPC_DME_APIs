---

description: "Task list for HPCDATAMGM-2256 – Trino and AWS archive credentials served only from the secrets store"
---

# Tasks: Trino and AWS archive credentials served only from the secrets store

**Jira**: [HPCDATAMGM-2256](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2256)

**Input**: Design documents from `specs/HPCDATAMGM-2256/`

**Prerequisites**: plan.md, spec.md, research.md (D1–D11), data-model.md, contracts/ (secrets-proxy.md, secret-format-and-naming.md, properties-changes.md), quickstart.md

**Tests**: Constitution Principle V: JUnit 5 + Mockito unit tests are REQUIRED for the new proxy, DAO and
locator logic. No Postman change (no endpoint change, plan § API Design).

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1–US4 from spec.md)
- All server paths are relative to `src/hpc-server/` unless they start with the repository root (`specs/`, `doc/`, `.specify/`)
- Java conventions (header, Javadoc on every handwritten method, banner sections, `@Autowired` fields, SLF4J `{}` logging, `HpcException`) per `src/hpc-server/.github/copilot-instructions.md`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Branch check and the AWS integration package refactor (research D11), done as a separate commit before feature code

- [X] T001 Confirm branch `features/HPCDATAMGM-2256` is based on `origin/releases/3.33.0` (`git merge-base --is-ancestor origin/releases/3.33.0 HEAD`)
- [X] T002 [P] `git mv` `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/s3/v1/impl/` (HpcDataTransferProxyImpl, HpcS3Connection, HpcS3ProgressListener) to `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/s3/v1/impl/` and change each `package` line to `gov.nih.nci.hpc.integration.aws.s3.v1.impl` (no other code change)
- [X] T003 [P] `git mv` `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/s3/v2/impl/` (HpcDataTransferProxyImpl, HpcS3Connection, HpcS3ConnectionCrtAsyncClient, HpcS3ConnectionFactory, HpcS3ConnectionNettyNioAsyncClient, HpcS3ProgressListener) to `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/s3/v2/impl/` and change each `package` line to `gov.nih.nci.hpc.integration.aws.s3.v2.impl`
- [X] T004 Update S3 bean class names in `hpc-integration-impl/src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml`: `hpcS3Connection`/`hpcS3DataTransferProxy` → `aws.s3.v2.impl.*`, and the commented-out SDK v1 block → `aws.s3.v1.impl.*`; bean ids and `hpc.integration.s3.*` placeholders unchanged
- [X] T005 [P] Update S3 class names in `hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-mock.xml` to `gov.nih.nci.hpc.integration.aws.s3.v1.impl.*`
- [X] T006 Verify `git grep -n -E 'gov\.nih\.nci\.hpc\.integration\.s3\.|gov/nih/nci/hpc/integration/s3/' -- src ':!*/src/test/*'` returns nothing (the old package; `hpc.integration.s3.*` properties are kept), run `mvn -B -DskipTests package` in `src/hpc-server`, and commit T002–T005 alone as `HPCDATAMGM-2256: Trino and AWS archive credentials served only from the secrets store` (body: "Move S3 integration packages under aws")

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain type, interfaces, the new property and build dependencies that every story needs

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [X] T007 [P] Add enumeration value `TRINO` to `HpcIntegratedSystem` in `hpc-domain-types/src/main/resources/schema/HpcUserTypes.xsd` (data-model.md `HpcIntegratedSystem.TRINO`; additive only)
- [X] T008 [P] Create interface `HpcSecretsProxy` with `getSystemAccountCredentials(HpcIntegratedSystem)` and `getSystemAccountCredentials(HpcIntegratedSystem, String discriminator)`, both `throws HpcException`, with full Javadoc of the contract (inputs, output, error types, no values in messages) in `hpc-integration-api/src/main/java/gov/nih/nci/hpc/integration/HpcSecretsProxy.java` per contracts/secrets-proxy.md
- [X] T009 [P] Create interface `HpcTrinoConnectionDAO` with `void connect(String username, String password) throws HpcException` and Javadoc in `hpc-dao-api/src/main/java/gov/nih/nci/hpc/dao/HpcTrinoConnectionDAO.java` per contracts/secrets-proxy.md
- [X] T010 [P] Add `hpc.integration.secrets.environmentPrefix=< Configure Me >` (comment: non-secret environment prefix of secret names, e.g. DEV, UAT, PROD; no `/`) next to the `hpc.service.systemAccount.aws.*` block in `hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties`, `hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties` and `hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties` (data-model.md `Environment Prefix.Source`, `Environment Prefix.Values`)
- [X] T011 [P] Add `software.amazon.awssdk:secretsmanager` (version from the existing v2 BOM) and test dependencies `mockito-core`, `mockito-junit-jupiter` (`junit-jupiter-api`/`-engine` already present; scope `test`, versions managed by the parent pom as in `hpc-app-service-impl/pom.xml`) to `hpc-integration-impl/pom.xml`
- [X] T012 [P] Add test dependencies `junit-jupiter-api`, `junit-jupiter-engine`, `mockito-core`, `mockito-junit-jupiter` (scope `test`) to `hpc-dao-impl/pom.xml` for the new JUnit 5 DAO tests (keep the existing JUnit 4 dependency)

**Checkpoint**: `mvn -B -DskipTests install` in `src/hpc-server` succeeds (new interfaces have no implementations yet and are not injected anywhere)

---

## Phase 3: User Story 1 - Apps get Trino and AWS archive credentials only from the secrets store (Priority: P1) 🎯 MVP

**Goal**: All 3 apps read the `<prefix>/TRINO` and `<prefix>/AWS` secrets in the standard format through `HpcSecretsProxy`, apply them to Trino and to the in-memory `AWS` accounts, never read or write credentials in properties/DB, and the removed properties are gone (Jira AC 1, 2, 3, 9, 10).

**Independent Test**: quickstart.md §4 scenarios 1–3: with `DEV/TRINO` and `DEV/AWS` provisioned, no Trino credentials or removed properties in the 3 files and wrong values in the `AWS` row, all 3 apps start and an auto-tiering search and an AWS S3 archive upload/download succeed; unit tests below pass.

### Implementation for User Story 1

- [X] T013 [US1] Implement `HpcSecretsProxyImpl` in `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImpl.java`: constructor `(String environmentPrefix, String region)` builds an SDK v2 `SecretsManagerClient` with `DefaultCredentialsProvider` and the region, plus a package-private constructor taking a `SecretsManagerClient` for tests; validate the prefix (data-model.md `Environment Prefix.Validation`); compute the name `<prefix>/<system.value()>[/<discriminator>]` (data-model.md `System Account Secret.Name`, contracts/secret-format-and-naming.md); call `GetSecretValue`; parse `SecretString` with Jackson in a package-private method enforcing data-model.md `System Account Secret.Value`, `System Account Secret.username`, `System Account Secret.password`; return a new `HpcIntegratedSystemAccount` (data-model.md `HpcIntegratedSystemAccount`); log `Read secret {}` with the name only. Failure mapping is completed in T028
- [X] T014 [US1] Register bean `hpcSecretsProxy` (class `gov.nih.nci.hpc.integration.aws.secretsmanager.impl.HpcSecretsProxyImpl`, constructor args `${hpc.integration.secrets.environmentPrefix}` and `${hpc.service.systemAccount.aws.region}`) near the auth proxies in `hpc-integration-impl/src/main/resources/META-INF/spring/hpc-integration-beans-configuration.xml`
- [X] T015 [P] [US1] Implement `HpcTrinoConnectionDAOImpl` in `hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/trino/impl/HpcTrinoConnectionDAOImpl.java`: `@Autowired @Qualifier("hpcTrinoDataSource") BasicDataSource`; `connect` synchronized on the data source: run a bounded test query on a separate connection opened with the pool's URL and the driver registered with the `DriverManager` (not a new driver instance per reload), then, unless the pool is open and the credentials are unchanged, set username/password and `restart()` the pool (restoring the previous credentials if the restart fails); report a failure as `HpcException(..., HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.VAST)` without the `SQLException` as cause and with a message that contains no credential value (only the SQL state and vendor error code of the driver's (deepest) `SQLException` and the cause chain's class names are logged, through the shared `gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics` (hpc-common))
- [X] T016 [US1] In `hpc-dao-impl/src/main/resources/META-INF/spring/hpc-dao-impl-beans-configuration.xml`: remove the `username`/`password` properties from `hpcTrinoDataSource`; remove `init-method="dbConnect"`, `depends-on="hpcSystemAccountLocator"` and the `depends-on` comment from `hpcTrinoAutoTieringDAO`; add bean `hpcTrinoConnectionDAO` (`gov.nih.nci.hpc.dao.trino.impl.HpcTrinoConnectionDAOImpl`)
- [X] T017 [P] [US1] Remove the private `dbConnect()` method and any fields/imports it alone used (e.g. `trinoAvailable`) from `hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/trino/impl/HpcAutoTieringDAOImpl.java` (leave the Oracle `HpcAutoTieringDAOImpl` and `HpcDataManagementConfigurationDAOImpl.dbConnect` untouched)
- [X] T018 [P] [US1] Make the system account row mapper decrypt `PASSWORD` only when the bytes are non-null and non-empty, else set `null`, in `hpc-dao-impl/src/main/java/gov/nih/nci/hpc/dao/oracle/impl/HpcSystemAccountDAOImpl.java` (data-model.md `System Account row AWS.PASSWORD`, `System Account row AWS.USERNAME`; TN-012)
- [X] T019 [US1] Refactor `hpc-app-service-impl/src/main/java/gov/nih/nci/hpc/service/impl/HpcSystemAccountLocator.java` per plan § "HpcSystemAccountLocator refactor" and data-model.md `Reload states`: remove the v1 SDK and json-simple imports, `refreshAwsSecret()`, `secretName`, `useSecretsManager`, `region`, `TRINO_*` constants, the `BasicDataSource` field and every `systemAccountDAO.update` call; add `@Autowired HpcSecretsProxy secretsProxy` and `@Autowired HpcTrinoConnectionDAO trinoConnectionDAO`; keep `@Value("${hpc.dao.trino.available:true}") Boolean trinoAvailable`; hold the 3 maps in one immutable snapshot in a `volatile` field and make `reload()` `synchronized`; `reload()` builds new local maps from the DAO, overlays the `AWS` secret on every loaded account with `integratedSystem == AWS` (singular and data transfer maps; data-model.md `In-memory AWS overlay`) only if such an account exists (data-model.md `System Account row AWS.SYSTEM`: presence = configured), keeping data-model.md `System Account row AWS.DATA_TRANSFER_TYPE` and `System Account row AWS.CLASSIFIER` from the row, calls `trinoConnectionDAO.connect(...)` with the `TRINO` secret only if `trinoAvailable`, then publishes the snapshot and calls `dataMgmtConfigLocator.reload()`; an `HpcException` from loading, a secret or Trino propagates before publishing, and one from `dataMgmtConfigLocator.reload()` leaves the new snapshot published. Update Javadoc of every changed method
- [X] T020 [P] [US1] Remove the `aws-java-sdk-secretsmanager` and `commons-dbcp2` dependencies from `hpc-app-service-impl/pom.xml` (confirm with `git grep` that nothing else in the module uses `org.apache.commons.dbcp2` or `com.amazonaws.services.secretsmanager`)
- [X] T021 [P] [US1] Remove `aws-java-sdk-secretsmanager` from `<dependencyManagement>` in `pom.xml` and change the TODO comment above it to mention only `aws-java-sdk-s3` (preserve CRLF line endings if present)
- [X] T022 [US1] Remove `hpc.service.systemAccount.aws.secretName`, `hpc.service.systemAccount.aws.useSecretsManager`, `hpc.dao.trino.username` and `hpc.dao.trino.password` (and their comments) from `hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties`, `hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties` and `hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`; reword the `hpc.service.systemAccount.aws.region` comment as the secrets store region; keep `hpc.dao.trino.available`, host, port, url, maxActive, timezone (contracts/properties-changes.md)
- [X] T023 [US1] Add mock beans `hpcSecretsProxy` (`HpcSecretsProxy`) and `hpcTrinoConnectionDAO` (`HpcTrinoConnectionDAO`) to `hpc-ws-rs-test/src/test/resources/META-INF/spring/hpc-ws-rs-test-configuration.xml` (or the file where the locator's other dependencies are mocked); the context creates `HpcSystemAccountLocator` (line 32) and will not start without them

### Tests for User Story 1 (REQUIRED - Constitution V)

- [X] T024 [P] [US1] Create `hpc-integration-impl/src/test/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImplTest.java` (JUnit 5 + Mockito, mocked `SecretsManagerClient`): valid secret → `HpcIntegratedSystemAccount` with verbatim values and `integratedSystem` set; requested name is `<prefix>/AWS` and `<prefix>/TRINO`; old AWS format (`AccessKeyId`/`SecretAccessKey`) and old Trino format (`hpc.dao.trino.username`/`hpc.dao.trino.password`) are rejected
- [X] T025 [P] [US1] Rewrite `hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSystemAccountLocatorTest.java` (mocks `HpcSystemAccountDAO`, `HpcSecretsProxy`, `HpcTrinoConnectionDAO`, `HpcDataManagementConfigurationLocator`): AWS accounts in the singular and data transfer maps get the secret's `username`/`password` while data transfer type and classifier come from the row (data-model.md `System Account row AWS.DATA_TRANSFER_TYPE`, `System Account row AWS.CLASSIFIER`); `AWS` row `USERNAME`/`PASSWORD` values are ignored; other systems keep DB credentials; `trinoConnectionDAO.connect` gets the `TRINO` secret's values; `systemAccountDAO.update`/upsert is never called; the AWS secret is read once per reload
- [X] T026 [P] [US1] Create `hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/oracle/impl/HpcSystemAccountDAOImplTest.java`: row mapper with null and empty `PASSWORD` → `password == null` and no decrypt call; non-empty `PASSWORD` → decrypted value
- [X] T027 [P] [US1] Create `hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/trino/impl/HpcTrinoConnectionDAOImplTest.java`: `connect` sets username and password on the data source, restarts it, opens and closes one connection

**Checkpoint**: `mvn -B -pl hpc-integration-impl,hpc-dao-impl,hpc-app-service-impl -am package -Dtest='HpcSecretsProxyImplTest,HpcTrinoConnectionDAOImplTest,HpcSystemAccountDAOImplTest,HpcSystemAccountLocatorTest' -Dsurefire.failIfNoSpecifiedTests=false` passes; US1 deployable to DEV1

---

## Phase 4: User Story 2 - Apps start only with what is configured and fail clearly otherwise (Priority: P2)

**Goal**: Secrets are read only for configured systems, and every secret or Trino failure stops startup (or a reload) with a value-free error naming system, secret and key (Jira AC 6, 7, 8).

**Independent Test**: quickstart.md §4 scenarios 5–7, plus the unit tests below.

### Implementation for User Story 2

- [X] T028 [US2] Complete failure handling in `hpc-integration-impl/src/main/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImpl.java` per contracts/secrets-proxy.md: map `ResourceNotFoundException`, access denied / other `SecretsManagerException`, `SdkClientException` (unreachable), missing `SecretString` (binary only), invalid JSON, non-object, missing/empty/non-string `username` or `password`, and any extra key (counted, not named, in the message – TN-013, FR-012) to `HpcException` with `SPRING_CONFIGURATION_ERROR`; messages name system, secret and (for `username`/`password`) the key only and never include values or unexpected key names or SDK/Jackson message text; `null` system or blank/`/`-containing discriminator → `INVALID_REQUEST_INPUT`; invalid prefix in the constructor → `SPRING_CONFIGURATION_ERROR` (data-model.md `Environment Prefix.Validation`, `System Account Secret.Value`, `System Account Secret.username`, `System Account Secret.password`)

### Tests for User Story 2 (REQUIRED - Constitution V)

- [X] T029 [P] [US2] Extend `hpc-integration-impl/src/test/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImplTest.java` with one test per failure in T028 asserting error type, that the message contains system, secret name and (where applicable) key, and that it contains none of the secret values; plus invalid prefix (blank, contains `/`) and invalid discriminator
- [X] T030 [P] [US2] Extend `hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSystemAccountLocatorTest.java`: `trinoAvailable=false` → no `TRINO` read and no `connect`; no `AWS` row → no `AWS` read; proxy failure on reload → `HpcException` propagates, previously published maps unchanged, `dataMgmtConfigLocator.reload()` not called; `connect` failure → same
- [X] T031 [P] [US2] Extend `hpc-dao-impl/src/test/java/gov/nih/nci/hpc/dao/trino/impl/HpcTrinoConnectionDAOImplTest.java`: `SQLException` from the test connection → `HpcException` with `DATABASE_ERROR`, message without the username or password

**Checkpoint**: US1 and US2 unit tests pass; a misconfigured app refuses to start with a clear error

---

## Phase 5: User Story 3 - Several environments share one secrets store (Priority: P2)

**Goal**: Each environment reads only `<its prefix>/*`; environments with the same prefix read the same secrets; the name accepts a per-row discriminator for later stories (Jira AC 4; FR-004, FR-007).

**Independent Test**: quickstart.md §4 scenario 8, plus the unit tests below.

- [X] T032 [P] [US3] Extend `hpc-integration-impl/src/test/java/gov/nih/nci/hpc/integration/aws/secretsmanager/impl/HpcSecretsProxyImplTest.java`: proxies built with `DEV` and `DEVX` request `DEV/AWS` and `DEVX/AWS` respectively; two proxies with the same prefix request the same name; the discriminator overload requests `<prefix>/GLOBUS/<discriminator>` (data-model.md `System Account Secret.Name`)
- [X] T033 [US3] Add a "Secrets store environment prefix" subsection to `doc/development/HPC_Admin_Guide.docx`: choosing prefixes by environment class (DEV for DEV1+DEV2, UAT, PROD) and an IAM policy example limiting the read identity to `arn:aws:secretsmanager:<region>:<account>:secret:<prefix>/*` (plan § Hardware Architecture; data-model.md `Environment Prefix.Relationship`: same prefix → same secrets, IAM read identity scoped to `<prefix>/*`)

**Checkpoint**: naming and prefix isolation verified by unit tests; operator guidance for prefix-scoped access drafted

---

## Phase 6: User Story 4 - Rotated credentials are used without DB or properties changes (Priority: P3)

**Goal**: After rotating a secret, the next reload (restart or system account registration) uses the new values, and `HPC_SYSTEM_ACCOUNT` is never written (Jira AC 5).

**Independent Test**: quickstart.md §4 scenario 4, plus the unit tests below.

- [X] T034 [P] [US4] Extend `hpc-app-service-impl/src/test/java/gov/nih/nci/hpc/service/impl/HpcSystemAccountLocatorTest.java`: two successive `reload()` calls with different secret values publish the new AWS credentials and call `connect` with the new Trino credentials; `systemAccountDAO` write methods are never invoked
- [X] T035 [US4] Confirm that `HpcSecurityServiceImpl` (system account registration, `systemAccountLocator.reload()` near line 565) in `hpc-app-service-impl/src/main/java/gov/nih/nci/hpc/service/impl/HpcSecurityServiceImpl.java` propagates the locator's `HpcException` without swallowing it; change nothing unless it catches and hides the error

**Checkpoint**: All user stories independently functional

---

## Phase 7: Polish, Documentation & Release Readiness

**Purpose**: Cross-cutting work required before the PR is merged

- [X] T036 [P] Update `src/hpc-server/.github/copilot-instructions.md`: Integrations section packages `aws.s3.v1`, `aws.s3.v2` (prefer v2) and `aws.secretsmanager` (`HpcSecretsProxy`); Database § Trino: remove `username`/`password` from the `hpc.dao.trino.*` list, replace the `init-method="dbConnect"` sentence with the `HpcTrinoConnectionDAO` credential/connection-test flow from the locator
- [X] T037 [P] Patch-amend `.specify/memory/constitution.md` Principle VI: `s3.v2` → `aws.s3.v2`; bump version 1.2.0 → 1.2.1, update **Last Amended** and the Sync Impact Report comment
- [X] T038 [P] Update `.github/copilot-instructions.md` only if it references `s3.v1`/`s3.v2` packages or the removed properties (check with `git grep`); otherwise no change
- [X] T039 Update `doc/development/HPC_Admin_Guide.docx` (after T033): secrets store setup (read identity, `hpc.integration.secrets.environmentPrefix`, naming `<prefix>/<HpcIntegratedSystem>`, standard format `{"username","password"}`, provisioning and rotating `TRINO` and `AWS`, removed properties, optional nullable/clear SQL from quickstart.md §5)
- [X] T040 [P] Update `doc/development/AWS IAM Key Rotation.docx`: the rotation automation must write `<prefix>/AWS` in the standard format (`username` = access key ID, `password` = secret access key); old secret retired after verification; keep the old key active until all 3 apps (API server, scheduler, scheduler-migration) have reloaded, in-flight transfers finish and presigned URLs issued with the old key have expired or been replaced; while any environment sharing the key still runs the previous release, or the rollback window is open, update both secret formats and reload every app, and do not deactivate the key stored in the `AWS` row, or defer the rotation (plan § Failure Handling)
- [X] T041 Run `mvn -B clean install` in `src/hpc-server`; confirm the quickstart §1 dependency check prints `OK: no v1 Secrets Manager SDK` and `git grep -n -E 'useSecretsManager|aws\.secretName|hpc\.dao\.trino\.(username|password)|gov\.nih\.nci\.hpc\.integration\.s3\.|gov/nih/nci/hpc/integration/s3/' -- src ':!*/src/test/*'` → no matches (tests keep the old secret format on purpose; `hpc.integration.s3.*` properties are kept)
- [X] T042 Provision `DEV/TRINO` and `DEV/AWS` (quickstart.md §2, placeholders only), set the DEV properties (quickstart.md §3), deploy API and scheduler WARs to DEV1 with `/hpc-deploy`, and run quickstart.md §4 scenarios 1–8 (SC-001 to SC-006)
  - Note (2026-12-15): DEV1 build #933 / deploy #968 from `origin/features/HPCDATAMGM-2256`; DEV1 reads secrets as IAM user `ncif-hpcdm-svc2` (interim – replace with a dedicated read-only user scoped to `DEV/*`). Observed: startup logs `Read secret DEV/AWS`, `Read secret DEV/TRINO`, `Connected to Trino DB` (SSLVerification=FULL); deployed properties free of removed keys; AWS archive transfer OK. Scenarios 3–8 marked passed on developer confirmation.
- [X] T043 Confirm the deployment order in plan.md § Configuration & Deployment (IAM role, secrets, properties, deploy, verify, rotation automation before next run, delete old secrets) is in the PR description for DEV/UAT/PROD
- [X] T044 If implementation drifted from plan.md, run `/speckit-reconcile-run`, then regenerate the design doc with `/hpc-design-doc`
- [X] T045 [P] Reject blank and `< Configure Me >` placeholder secret values in `HpcSecretsProxyImpl.getRequiredValue` (values still verbatim) and add `HpcSecretsProxyImplTest` cases (PR #279 review)
- [X] T046 [P] Add `hpc-common` `gov.nih.nci.hpc.util.HpcSqlExceptionDiagnostics` (deepest `SQLException` codes + cause chain class names, no messages) with `HpcSqlExceptionDiagnosticsTest`, and use it in both `HpcTrinoConnectionDAOImpl` catch blocks (PR #279 review)
- [X] T047 Create `utils/secrets-rollout/` (`hpc_secret_provision.py`, `hpc_secrets_common.py`, `tests/`, `README.md`): no-echo input, owner-only temporary file, stop on any AWS error, verify existing secrets instead of overwriting, read back after create; tested against a fake AWS CLI; quickstart.md §2 calls it (PR #279 review, constitution Development Workflow: operator logic is tested code)
- [X] T048 Update `doc/development/HPC_Admin_Guide.docx` (Secrets store credentials): non-blank, non-placeholder values; provisioning with `hpc_secret_provision.py` instead of `cat`/`create-secret` shell; rotation from an owner-only file outside the checkout (PR #279 review)
- [X] T049 Harden `utils/secrets-rollout`: stop on `GetPassWarning` before echoed input (`prompt_hidden`), re-read an existing secret after the prompts, require the system's exact field set (`SYSTEM_FIELDS`), report AWS CLI failures by error code only, run the tests under `utils/secrets-rollout/target/` (PR #275/#279 review)
- [X] T050 Report an AWS CLI failure only by a code from the fixed `AWS_ERROR_CODES` list, and only when AWS CLI v2 exits 254 and its whole error output is the requested operation's error line; treat anything else (including an embedded `ResourceNotFoundException`) as an unrecognized error that stops. Exit 2 for an invalid `--name` or `--fields` value. Tests in `tests/test_hpc_secrets_common.py` and `tests/test_hpc_secret_provision.py` (PR #275/#279 review)
- [X] T051 Write a registered system account and reload the accounts in one Oracle transaction (`HpcSystemAccountLocator.writeAndReload` with `hpcOracleTransactionTemplate`; publish only after the commit), so a failed reload or commit rolls the write back and keeps the previous accounts; remove `validateSecretCredentials`. Tests in `HpcSystemAccountLocatorTest`; assert no cause on secrets proxy configuration errors (`HpcSecretsProxyImplTest`); quickstart §1 dependency check runs from `src/hpc-server` and fails closed (PR #279 review)
- [X] T052 Apply a reload only after the commit: split `HpcTrinoConnectionDAO.connect` into `testConnection` (before) and `applyCredentials` (after, can't fail; new `HpcTrinoDataSource` swaps in a new lazily connecting pool and closes the old one instead of `restart()`), split `HpcDataManagementConfigurationLocator.reload` into `prepare`/`publish`, and treat a `DataAccessException` from the transaction (translated commit failure) like a `TransactionException`. Tests in `HpcSystemAccountLocatorTest`, `HpcTrinoConnectionDAOImplTest`, `HpcTrinoDataSourceTest`, `HpcDataManagementConfigurationLocatorTest` (converted to JUnit 5 so it runs) (PR #275/#279 review)
- [X] T053 Publish all related data-management configuration maps through one immutable `Configurations` snapshot and expose only snapshot-backed `Map` views; serialize `HpcSystemAccountLocator.reload()`/`writeAndReload()` with independent configuration reloads by holding the configuration locator monitor through prepare and publication (after commit for writes); test immutable published views and shared-monitor ownership; document the lock order and stale-publication prevention in plan.md, research.md and data-model.md (PR #275/#279 review)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies. T002/T003 → T004/T005 → T006 (separate commit)
- **Foundational (Phase 2)**: After Setup (T011 edits the same module as the moved S3 code). BLOCKS all user stories
- **US1 (Phase 3)**: After Foundational. MVP
- **US2 (Phase 4)**: After US1 – extends `HpcSecretsProxyImpl` and the tests created in US1
- **US3 (Phase 5)**: After T013/T024 (name computation and test class exist); independent of US2
- **US4 (Phase 6)**: After T019/T025 (locator and its test exist); independent of US2/US3
- **Polish (Phase 7)**: After the desired stories; T039 after T033

### Within User Story 1

- T013 → T014 (bean needs the class); T015 → T016 (bean needs the class)
- T017, T018, T020, T021 independent of each other
- T019 after T008, T009 (interfaces) – it does not need T013/T015 to compile
- T022 after T019 and T016 (nothing may still read the removed properties)
- T023 after T019
- Tests T024–T027 after their class (T013, T019, T018, T015)

### Parallel Opportunities

- Phase 1: T002 ∥ T003, then T004 ∥ T005
- Phase 2: T007–T012 all in parallel (different files)
- US1: T013 ∥ T015 ∥ T017 ∥ T018 ∥ T020 ∥ T021 ∥ T019; tests T024–T027 in parallel
- US2: T029 ∥ T030 ∥ T031 (after T028 for T029)
- US3 and US4 can run in parallel after US1
- Polish: T036, T037, T038, T040 in parallel; T039 after T033 (same docx)

---

## Parallel Example: User Story 1

```text
# After Phase 2:
Task: "Implement HpcSecretsProxyImpl in hpc-integration-impl/.../aws/secretsmanager/impl/HpcSecretsProxyImpl.java"
Task: "Implement HpcTrinoConnectionDAOImpl in hpc-dao-impl/.../dao/trino/impl/HpcTrinoConnectionDAOImpl.java"
Task: "Null-safe PASSWORD decrypt in hpc-dao-impl/.../dao/oracle/impl/HpcSystemAccountDAOImpl.java"
Task: "Refactor HpcSystemAccountLocator in hpc-app-service-impl/.../service/impl/HpcSystemAccountLocator.java"

# After the classes exist:
Task: "HpcSecretsProxyImplTest", "HpcSystemAccountLocatorTest", "HpcSystemAccountDAOImplTest", "HpcTrinoConnectionDAOImplTest"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phase 1: Setup (package refactor commit)
2. Phase 2: Foundational
3. Phase 3: User Story 1
4. **STOP and VALIDATE**: unit tests, `mvn clean install`, DEV1 scenarios 1–3
5. Note: US1 alone already fails startup on a bad secret (strict parse), but error messages are only complete after US2 – do not promote beyond DEV before US2

### Incremental Delivery

1. Setup + Foundational → foundation ready
2. US1 → DEV1 (MVP)
3. US2 → clear failures; DEV1 scenarios 5–7
4. US3 + US4 → prefix isolation and rotation; DEV1 scenarios 4, 8
5. Polish → PR to `releases/3.33.0` → UAT

---

## Notes

- [P] tasks = different files, no dependencies
- Never put secret values in code, tests (use obvious fakes such as `test-user`/`test-pass`), properties, logs or docs
- Commit messages use `HPCDATAMGM-2256: Trino and AWS archive credentials served only from the secrets store`
- Stop at any checkpoint to validate the story independently
