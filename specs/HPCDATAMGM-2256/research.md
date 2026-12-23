# Research: Trino and AWS archive credentials served only from the secrets store

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Jira**: [HPCDATAMGM-2256](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2256)

No `NEEDS CLARIFICATION` remained in the spec or Technical Context. The decisions below resolve the
design choices left to the plan (TN-006, TN-009, TN-010, TN-011) and record the current-code findings
they are based on.

## Current state (as found in `releases/3.33.0`)

- `HpcSystemAccountLocator` (`hpc-app-service-impl`) imports the AWS SDK **v1** Secrets Manager client
  directly (`com.amazonaws.services.secretsmanager.*`), violating Principle VI. Behind
  `hpc.service.systemAccount.aws.useSecretsManager`, `refreshAwsSecret()`:
  - builds the v1 client with **static credentials taken from the `AWS` row** of `HPC_SYSTEM_ACCOUNT`
    (the S3 archive account doubles as the secrets-store read identity, contrary to TN-008);
  - reads the secret named by `hpc.service.systemAccount.aws.secretName`, parses `AccessKeyId` /
    `SecretAccessKey` with json-simple, **logs the raw secret on a parse error**, and **writes the key
    back to `HPC_SYSTEM_ACCOUNT`** when it differs;
  - if Trino is available, reads secret `trino` (keys `hpc.dao.trino.username` / `hpc.dao.trino.password`)
    and, in `synchronized (trinoDataSource)`, sets them on the `hpcTrinoDataSource` `BasicDataSource`
    injected into the app layer, then `restart()`s it.
- `reload()` fills the account maps in place (no swap); a failure mid-reload can leave partial data.
- `hpcTrinoDataSource` takes `${hpc.dao.trino.username}` / `${hpc.dao.trino.password}` from properties;
  `hpcTrinoAutoTieringDAO` has `init-method="dbConnect"` and `depends-on="hpcSystemAccountLocator"`.
- Before T018, `HpcSystemAccountDAOImpl`'s row mapper always called
  `HpcEncryptor.decrypt(rs.getBytes("PASSWORD"))`; a `NULL` column made `decrypt` log a "Failed to
  decrypt" error with an NPE and return null.
- `hpc-integration-impl` already uses AWS SDK v2 (BOM `amazon-aws-v2.version` 2.54.12) and Jackson;
  it has no `src/test` and no test dependencies.
- No existing property names the environment or class of environments (searched the 3 properties
  files for env/tier/stage/instance-like keys).

## Decisions

### D1 – Secrets access behind a new HPC proxy interface

- **Decision**: Add `gov.nih.nci.hpc.integration.HpcSecretsProxy` to `hpc-integration-api`, using HPC
  types only:
  `HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system)` and
  `getSystemAccountCredentials(HpcIntegratedSystem system, String discriminator)`, both
  `throws HpcException`. Consumers (the locator now; 2257/2258/2263/2265 later) depend only on it.
- **Rationale**: Principle VI and TN-009/FR-018: switching to another store (e.g. Vault) is a new
  `HpcSecretsProxy` implementation plus a bean class change; consumers are untouched. Returning the
  existing `HpcIntegratedSystemAccount` (username/password) keeps the standard format generic (TN-007).
- **Alternatives**: A `Map<String,String>` return – rejected: leaks key names to consumers and invites
  per-system keys. Keeping SDK calls in the locator – rejected: Principle VI, and the existing violation
  must be moved when the class is modified.

### D2 – AWS Secrets Manager implementation with SDK v2 and the default credentials chain

- **Decision**: `gov.nih.nci.hpc.integration.aws.secretsmanager.impl.HpcSecretsProxyImpl` in
  `hpc-integration-impl`, using `software.amazon.awssdk:secretsmanager` (`SecretsManagerClient`,
  `GetSecretValueRequest`) built with `DefaultCredentialsProvider` and the region from the existing
  `hpc.service.systemAccount.aws.region`. Registered as bean `hpcSecretsProxy` in
  `hpc-integration-beans-configuration.xml`. The client is created once in the constructor/init and
  reused.
- **Rationale**: TN-010 (SDK v2), TN-008/FR-017 (read identity is the host's instance profile/role or
  the standard AWS environment chain – never properties or DB). Region is non-secret configuration and
  already exists in all 3 files.
- **Alternatives**: `StaticCredentialsProvider` from the `AWS` row – rejected: TN-008. AWS Secrets
  Manager caching client (`aws-secretsmanager-caching-java`) – rejected: extra dependency; secrets are
  read only at start/reload.

### D3 – Secret name convention and environment prefix

- **Decision**: Name = `<prefix>/<HpcIntegratedSystem value>[/<discriminator>]`, e.g. `DEV/TRINO`,
  `DEV/AWS`; later `DEV/GLOBUS/<discriminator>` (2265). The prefix comes from a **new non-secret
  property** `hpc.integration.secrets.environmentPrefix`, required in all 3 properties files; it must be
  non-blank, letters, digits and `_+=.@-` only (no `/`). The proxy (not the consumer) builds the name, so a different store
  can apply its own path rules.
- **Rationale**: TN-004/TN-005/TN-006/FR-003/FR-004/FR-007. No existing environment property exists.
  `/` separators let the read identity's IAM policy be scoped to `arn:...:secret:<prefix>/*`.
- **Alternatives**: Reuse `hpc.service.systemAccount.aws.secretName` as a prefix – rejected: FR-016
  removes it, and TN-004 forbids configured names. `-` or `_` separators – rejected: ambiguous with
  discriminators and harder to scope in IAM.

### D4 – Strict standard secret format, errors without values

- **Decision**: The secret string must parse as a JSON object whose key set is exactly
  `{username, password}`, both JSON strings, neither empty, blank nor the `< Configure Me >` placeholder of the bundled properties. Values are used verbatim (no trim). Any
  other case – not found, access denied, store unreachable/other SDK error, binary-only secret, invalid
  JSON, non-object, missing key, non-string, empty, blank or placeholder value, any extra key (including the old
  `AccessKeyId`/`SecretAccessKey` and `hpc.dao.trino.*` keys) – throws
  `HpcException(message, HpcErrorType.SPRING_CONFIGURATION_ERROR)` naming the system, the secret name and
  the missing or invalid key (for unexpected keys, only their number, not their names). Messages never include values; SDK/Jackson exception messages are not appended
  (Jackson parse messages can echo source text), only the exception class name.
- **Rationale**: FR-006, FR-011, FR-012, TN-007, TN-013 (clarified: extra key fails; amended 2026-12-15 after review: the error counts unexpected keys but doesn't name them, since a key may itself be a secret).
  `reload()` is the locator's Spring `init-method`, so the exception fails app start (Jira AC 8).
  `SPRING_CONFIGURATION_ERROR` matches existing startup-configuration failures.
- **Alternatives**: Ignore extra keys – rejected by the user's clarification (TN-013). A new
  `HpcErrorType` – rejected: unnecessary domain-types change.

### D5 – Locator: read-only overlay, build-then-swap, no DB write

- **Decision**: Rewrite `HpcSystemAccountLocator.reload()`:
  1. Build **new** singular/multi maps from `HPC_SYSTEM_ACCOUNT` as today.
  2. If any loaded account has `integratedSystem == AWS`, read `HpcSecretsProxy` once for `AWS` and set
     that secret's `username`/`password` on **copies** of those accounts (all maps where the AWS row
     appears); otherwise do not read the AWS secret.
  3. If `hpc.dao.trino.available=true`, read the `TRINO` secret and pass it to the Trino DAO (D6).
  4. Only when all steps succeed, apply the Trino credentials and publish the new maps and
     configurations as snapshots; for `writeAndReload`, this happens only after the transaction
     commits. The data management configuration locator holds all its related maps in one immutable
     `Configurations` snapshot, and its map views read from that snapshot.
  - Serialize reload writers with a shared `RELOAD_LOCK` across preparation, commit (when
    applicable) and publication, so a slower reload cannot overwrite a newer result with stale
    prepared maps. Publish accounts and configurations together under a separate, short-held
    `PUBLICATION_LOCK`. Transfer readers capture that consistent pair under the publication lock,
    then select a pool and query Globus usage without holding it, so reload preparation and Oracle
    round trips do not block readers.
  Remove `refreshAwsSecret()`, all v1 imports, json-simple use, `secretName`, `useSecretsManager`, the
  `TRINO_*` constants, the `BasicDataSource` field and every `systemAccountDAO.update` call.
- **Rationale**: FR-002, FR-008, FR-010, FR-013, FR-015, TN-001, TN-003, and the spec edge case that a
  failed reload must not replace credentials in use. The AWS row still decides whether AWS is configured
  and supplies data transfer type and classifier. Ignoring the row's `USERNAME`/`PASSWORD` makes the
  optional clearing step safe (TN-012).
- **Alternatives**: Write the secret back to the DB (today's behaviour) – rejected: FR-008/TN-001.
  Fetch secrets lazily on each `getSystemAccount` – rejected: per-call latency and cost, and failures
  would surface mid-transfer instead of at start.

### D6 – Trino credentials applied through a downward DAO call

- **Decision**: Add a DAO API `gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO` with
  `void testConnection(String username, String password) throws HpcException` and
  `void applyCredentials(String username, String password)`, implemented by
  `gov.nih.nci.hpc.dao.trino.impl.HpcTrinoConnectionDAOImpl` (bean `hpcTrinoConnectionDAO`).
  `testConnection` runs `SELECT 1` on a separate connection and throws `DATABASE_ERROR`/`VAST` on
  failure (message without values); the pool is not touched. `applyCredentials` can't fail: unless the
  pool already uses the credentials, it has `hpcTrinoDataSource` (now `HpcTrinoDataSource`, a delegating
  data source) swap in a new lazily connecting pool and close the old one. The locator (app layer) tests
  after reading the `TRINO` secret and applies only after the registration commit (a dbcp2 `restart()`
  opens connections, so it could fail or hang after the commit, and changing the pool before the commit
  would leave it changed by a rolled-back registration). Remove `username`/`password` from the
  `hpcTrinoDataSource` bean, and remove `init-method="dbConnect"` and `depends-on` from
  `hpcTrinoAutoTieringDAO` (its private `dbConnect` is deleted; the connection test now runs in
  `testConnection`). Remove `commons-dbcp2` from `hpc-app-service-impl`.
- **Rationale**: TN-011 – the DAO never calls up into app services; the app service calls down. It also
  removes the JDBC pool type from the app layer. The `HpcAutoTieringDAO` interface (with an Oracle
  implementation) stays unchanged.
- **Alternatives**: Keep injecting `BasicDataSource` into the locator – works but leaks a persistence
  detail upward; rejected as the class is being refactored. Trino DAO pulls credentials from
  `HpcSecretsProxy` itself – rejected: puts integration calls in the DAO layer and duplicates the
  secret-reading flow. Add `setCredentials` to `HpcAutoTieringDAO` – rejected: forces a no-op in the
  Oracle implementation.

### D7 – Null-safe password decrypt

- **Decision**: In `HpcSystemAccountDAOImpl`'s row mapper, identify the system before reading
  credentials. For `AWS`, do not read `USERNAME` or `PASSWORD`; for other systems, decrypt
  `PASSWORD` only when the bytes are non-null and non-empty, otherwise set it to `null`.
- **Rationale**: New-release AWS credentials come only from Secrets Manager, while legacy database
  values remain available for rollback. Avoid retaining their plaintext in memory or logging
  decrypt errors when loading the AWS row.
- **Alternatives**: Change `HpcEncryptor.decrypt` – rejected: shared utility with wider blast radius.

### D8 – Dependencies

- **Decision**: Remove `com.amazonaws:aws-java-sdk-secretsmanager` from `src/hpc-server/pom.xml`
  `dependencyManagement` and from `hpc-app-service-impl/pom.xml` (update the v1 TODO comment). Add
  `software.amazon.awssdk:secretsmanager` (BOM-managed, no version) to `hpc-integration-impl/pom.xml`.
  Add test-scope `mockito-core` and `mockito-junit-jupiter` (versions managed by the parent) to
  `hpc-integration-impl`, which already has JUnit 5 (`junit-jupiter-api`, `-engine`). Keep v1
  `aws-java-sdk-s3` (still used by `HpcMetadataValidator`).
- **Rationale**: TN-010; Principle IV (no new third-party library – the v2 module comes from the existing
  BOM; test libraries already used by other modules); Principle V.
- **Alternatives**: None viable.

### D9 – JSON parsing with Jackson

- **Decision**: Parse with Jackson `ObjectMapper.readTree` and inspect `JsonNode` types/field names.
- **Rationale**: Already a dependency of `hpc-integration-impl`; gives exact key-set and string-type
  checks. json-simple silently accepts types and is being phased out of this path.
- **Alternatives**: json-simple – rejected (looser typing).

### D10 – No schema, REST, Postman, UI or CLI change

- **Decision**: No DDL or migration script; the optional nullable/clear steps are operational SQL in the
  Admin Guide/quickstart only. `HpcIntegratedSystem` gains `TRINO` in `HpcUserTypes.xsd` (additive enum
  value). No endpoint, Postman request, Web or CLI change.
- **Rationale**: TN-002, TN-012, spec API Compatibility. `initSystemAccountsData` iterates all enum
  values, so `TRINO` adds one harmless empty DB query; a stray `TRINO` row is never used for Trino.
- **Alternatives**: Deliver the nullable DDL – rejected: TN-012 (operational and optional).

### D11 – Integration packages grouped by integrated party, then service

- **Decision**: Implementation packages in `hpc-integration-impl` follow
  `gov.nih.nci.hpc.integration.<party>.<service>[.<version>].impl`. For AWS: the new
  `aws.secretsmanager.impl` (`HpcSecretsProxyImpl`), and the existing S3 packages move from
  `s3.v1.impl` / `s3.v2.impl` to `aws.s3.v1.impl` / `aws.s3.v2.impl`. Single-service parties keep
  their current packages (`globus.impl`, `box.impl`, …). Rename only: `git mv`, `package` lines, class
  names in `hpc-integration-beans-configuration.xml` and `hpc-ws-rs-test-mock.xml`, the hpc-server
  Copilot instructions and the constitution's `s3.v2` reference. Bean ids and `hpc.integration.s3.*`
  property keys are unchanged, so no environment configuration changes. Done as a separate commit on
  the feature branch.
- **Rationale**: Developer direction: packages start with the integrated party, and AWS now has two
  services (S3 and Secrets Manager); later stories may add more. The S3 proxy also serves S3-compatible
  archives (Cloudian, VAST), but it is built on the AWS SDK, so `aws` fits. No Java code outside the
  moved packages imports them.
- **Alternatives**: `secrets.aws.impl` (function first) – rejected by the convention. Also renaming
  `hpc.integration.s3.*` properties – rejected: configuration change in every environment for no
  behaviour change.

### D12 – Preserve legacy AWS row credentials on metadata updates

- **Decision**: Updating an existing AWS account changes only `DATA_TRANSFER_TYPE` and
  `CLASSIFIER`; leave `USERNAME` and `PASSWORD` untouched for previous-release rollback. Keep the
  regular credential update behavior for non-AWS accounts.
- **Rationale**: The new release reads AWS credentials from Secrets Manager, but a rollback release
  still requires the legacy database credentials.
- **Alternatives**: Re-encrypt submitted AWS credentials during metadata updates – rejected: the
  request may contain placeholders and would overwrite working rollback credentials.
