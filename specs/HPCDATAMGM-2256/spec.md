# Feature Specification: Trino and AWS archive credentials served only from the secrets store

**Jira**: [HPCDATAMGM-2256](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2256)

**Feature Branch**: `features/HPCDATAMGM-2256`

**Target Release**: `releases/3.33.0`

**Created**: 2026-12-14

**Status**: Draft

**Input**: User description: "HPCDATAMGM-2256" (Jira user story "Trino and AWS archive credentials served only from the secrets store")

**Related**: Blocks HPCDATAMGM-2257, HPCDATAMGM-2258, HPCDATAMGM-2263, HPCDATAMGM-2265, HPCDATAMGM-2266. Related: HPCDATAMGM-2255. Design doc: `doc/development/AWS IAM Key Rotation.docx` (existing rotation of the AWS S3 archive key into AWS Secrets Manager).

## Background *(mandatory)*

Trino credentials are in the properties files of the 3 apps (API server, scheduler, scheduler-migration), together with its connection settings (host, port, URL, pool size, timezone) and the `hpc.dao.trino.available` switch that turns Trino on or off. The AWS S3 archive account is a row in the `HPC_SYSTEM_ACCOUNT` Oracle table (system `AWS`) holding the access key (`USERNAME`), secret key (`PASSWORD`, encrypted by HPC-DME code), data transfer type and classifier. `USERNAME` and `PASSWORD` are `NOT NULL` columns. In the current implementation, when `hpc.service.systemAccount.aws.useSecretsManager=true`, the keys are refreshed from AWS Secrets Manager (secret named by `hpc.service.systemAccount.aws.secretName`) and written back to the DB, authenticating with the S3 archive key itself. This story replaces that behavior; AWS metadata updates in the new release must preserve the legacy row credentials for rollback. HPCDATAMGM-2255 added Trino secret reading behind the same switch.

The existing secrets use different JSON keys per system. The Trino secret (`trino`) holds `hpc.dao.trino.username` and `hpc.dao.trino.password`, and the AWS secret holds `AccessKeyId` and `SecretAccessKey`.

The problem: these secrets live in properties files or the database, each system's secret is located and formatted differently, a secret name has to be configured per environment, and the secrets store can only be reached with the very key it is meant to protect. Several environments cannot safely share one secrets store.

The system accounts are loaded when each app starts and again when a system account is registered through the existing admin API.

## Scope *(mandatory)*

### In Scope

- The `TRINO` value in the `HpcIntegratedSystem` enum, and Trino credentials (username, password) from the secrets store
- The AWS S3 archive account credentials (access key and secret key)
- Removal of the `hpc.service.systemAccount.aws.useSecretsManager` property, the switch that enables/disables the secrets store
- The secrets access, reused by HPCDATAMGM-2257, HPCDATAMGM-2258, HPCDATAMGM-2263 and HPCDATAMGM-2265
- The secret naming convention, derived by code from an environment prefix and the `HpcIntegratedSystem` value, designed to be extended with a per-row discriminator for Globus pooled accounts (HPCDATAMGM-2265)
- The standard system account secret format (`username`, `password`)
- All 3 apps (API server, scheduler, scheduler-migration); all environments

### Out of Scope

- Oracle and LDAP credentials (HPCDATAMGM-2257)
- iRODS user key, HPC-DME token signing key and Oracle encryption key (HPCDATAMGM-2263)
- Credentials of other `HPC_SYSTEM_ACCOUNT` systems (HPCDATAMGM-2258) and Globus pooled accounts (HPCDATAMGM-2265)
- The `registerSystemAccount` admin API and dropping the `USERNAME` and `PASSWORD` columns (HPCDATAMGM-2266)
- A `TRINO` row in `HPC_SYSTEM_ACCOUNT`; Trino stays enabled or disabled by `hpc.dao.trino.available`
- Trino's non-credential settings (`hpc.dao.trino.available`, host, port, URL, pool size, timezone), which stay in properties
- Making `USERNAME` and `PASSWORD` in `HPC_SYSTEM_ACCOUNT` nullable, and clearing them on the AWS row. Both are optional operational steps, not delivered as code or release migration scripts.
- The AWS row's non-credential attributes (system, data transfer type, classifier), which stay in the DB
- Automated secret rotation
- Implementing a secrets store other than AWS Secrets Manager
- Migrating S3 data-transfer code off AWS SDK v1

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Apps get Trino and AWS archive credentials only from the secrets store (Priority: P1)

As an HPC-DME system administrator, I deploy the API server, scheduler and scheduler-migration with the Trino and AWS S3 archive account credentials provisioned only in the secrets store, so that these secrets no longer live in properties files or the database. The apps locate each secret by their environment and the system's `HpcIntegratedSystem` value, read it in one standard format, and use it to connect to Trino and the AWS S3 archive. Users of every client (REST API, web UI, CLI, `dm_*` scripts) and the scheduler keep using Trino-backed and AWS-archive-backed features unchanged.

**Why this priority**: This is the core outcome of the story and the foundation reused by HPCDATAMGM-2257, HPCDATAMGM-2258, HPCDATAMGM-2263 and HPCDATAMGM-2265.

**Independent Test**: In a DEV environment with the Trino and AWS secrets provisioned under the environment's prefix, no Trino credentials or secrets-store settings in the properties files, and the `AWS` row's `USERNAME`/`PASSWORD` set to wrong values, start all 3 apps and run an auto-tiering search against Trino and an upload/download against the AWS S3 archive; both succeed.

**Acceptance Scenarios**:

1. **Given** an environment's secrets are provisioned, `hpc.dao.trino.available=true` and the `AWS` row exists, **When** any of the 3 apps (API server, scheduler, scheduler-migration) starts, **Then** it connects to Trino and the AWS S3 archive using credentials from the secrets store, and the AWS account's data transfer type and classifier come from its `HPC_SYSTEM_ACCOUNT` row. (Jira AC 1)
2. **Given** Trino or the AWS archive account, **When** an app loads its credentials, **Then** it derives the secret name from the environment prefix and the `HpcIntegratedSystem` value (`TRINO` or `AWS`), with no secret name or reference stored in the DB or in properties. (Jira AC 2)
3. **Given** the Trino and AWS secrets are in the standard format (`username`, `password`; for AWS the access key and secret key), **When** an app loads them, **Then** both are read by the same generic code, with no per-system key names. (Jira AC 3)
4. **Given** the `AWS` row's `USERNAME` and `PASSWORD` columns still hold the old keys (or hold wrong values, or were cleared), **When** the apps access the AWS S3 archive, **Then** they use only the keys from the secrets store and ignore whatever is in those columns. (Jira AC 9)
5. **Given** the other `HPC_SYSTEM_ACCOUNT` rows are not migrated yet (HPCDATAMGM-2258, HPCDATAMGM-2265), **When** the apps use those systems, **Then** they keep working from their DB credentials as today. (Jira AC 9)
6. **Given** a deployed environment, **When** its properties files are inspected, **Then** they contain no Trino credential values, no secrets-store credential, and no `hpc.service.systemAccount.aws.useSecretsManager` or `hpc.service.systemAccount.aws.secretName`. (Jira AC 10)

---

### User Story 2 - Apps start only with what is configured and fail clearly otherwise (Priority: P2)

As an HPC-DME system administrator, I want each app to read only the secrets for the systems that are actually configured in its environment, and to refuse to start with a clear, value-free error when a required secret is missing, malformed or unreachable, so that misconfiguration is caught at deployment rather than during a user's transfer or search.

**Why this priority**: Environments differ (e.g. local/dev without Trino, environments without an AWS archive). Clear fail-fast behavior is what makes moving to secrets-only credentials safe to operate, but it builds on User Story 1.

**Independent Test**: Start an app with each configuration below and check that it starts or fails as stated, and that the error and logs name the system, secret or field but contain no credential value.

**Acceptance Scenarios**:

1. **Given** `hpc.dao.trino.available=false`, **When** an app starts, **Then** no Trino connection is attempted, the Trino secret is not read, and the app starts normally whether or not a Trino secret exists. (Jira AC 6)
2. **Given** no `AWS` row exists in an environment, **When** an app starts, **Then** the AWS archive account is treated as not configured (as today) and the app starts normally, whether or not an AWS secret exists. (Jira AC 7)
3. **Given** Trino is enabled or the `AWS` row exists, but the corresponding secret is missing, unreadable or missing `username` or `password` (e.g. still in the old per-system format), or the secrets store is unreachable, **When** an app starts, **Then** it fails to start with an error that names the system, secret or field, and never a value. (Jira AC 8)

---

### User Story 3 - Several environments share one secrets store (Priority: P2)

As an HPC-DME system administrator, I want several environments to share one secrets store, each reading only the secrets under its own environment prefix, so that I can run DEV, UAT and other lower environments against one store without collisions, and let environments of the same class (e.g. DEV1 and DEV2) share one set of secrets.

**Why this priority**: Enables the shared-store operating model the team wants, but the apps already deliver value (User Story 1) with one store per environment.

**Independent Test**: Provision Trino and AWS secrets with different values under two prefixes in one store, configure two environments with those prefixes, start an app in each and confirm each uses its own values; then give two environments the same prefix and confirm both use the same secrets.

**Acceptance Scenarios**:

1. **Given** two environments with different environment prefixes share one secrets store, each with its own Trino and AWS secrets, **When** an app in each environment starts, **Then** each resolves and reads only the secrets under its own prefix. (Jira AC 4)
2. **Given** two environments configured with the same prefix (e.g. DEV1 and DEV2), **When** their apps start, **Then** they read the same secrets. (Jira AC 4)

---

### User Story 4 - Rotated credentials are used without DB or properties changes (Priority: P3)

As an HPC-DME system administrator, I want to rotate the Trino or AWS archive credentials only in the secrets store, so that the apps use the new credentials after they are reloaded, without editing any properties file or database row, and the apps never copy credentials back into `HPC_SYSTEM_ACCOUNT`.

**Why this priority**: Rotation happens periodically (the AWS key on a fixed schedule), and removing the DB write-back closes the last place these credentials were persisted outside the store.

**Independent Test**: With the apps running, change the Trino and AWS secret values in the store to new valid credentials, reload (restart the app), confirm Trino and the AWS archive work with the new credentials, and confirm the `AWS` row in `HPC_SYSTEM_ACCOUNT` is unchanged.

**Acceptance Scenarios**:

1. **Given** the Trino or AWS archive credentials are rotated in the secrets store, **When** credentials are reloaded, **Then** the new credentials are used without any DB or properties change, and the app never writes credentials to `HPC_SYSTEM_ACCOUNT`. (Jira AC 5)

---

### Edge Cases

- `hpc.dao.trino.available=false` and no Trino secret exists: the app starts and never contacts the store for Trino. (Jira AC 6)
- No `AWS` row, with or without an AWS secret: the AWS archive is not configured and the AWS secret is not read. (Jira AC 7)
- Trino enabled or `AWS` row present, and the secret does not exist under the computed name, the read identity is not allowed to read it, or the store is unreachable: the app fails to start, naming the system and secret. (Jira AC 8)
- A secret still in the old per-system format (`AccessKeyId`/`SecretAccessKey`, or `hpc.dao.trino.username`/`hpc.dao.trino.password`), missing `username` or `password`, with an empty, blank, non-string or `< Configure Me >` placeholder value, with keys other than `username` and `password`, or that is not a JSON object: treated as invalid; the app fails to start, naming the system, the secret and the missing or invalid field (for keys other than `username` and `password`, only their number, FR-011), never a value. (Jira AC 8)
- The `AWS` row's `USERNAME`/`PASSWORD` hold old, wrong or cleared values (cleared only after the optional nullable step): ignored; only the secret is used. (Jira AC 9)
- Other `HPC_SYSTEM_ACCOUNT` rows (e.g. Cloudian, VAST, Globus pooled accounts): unaffected, still use DB credentials. (Jira AC 9)
- Environments with the same prefix (DEV1 and DEV2) read the same secrets; environments with different prefixes never read each other's secrets. (Jira AC 4)
- A reload after app start (e.g. triggered by registering a system account) cannot read a secret: the reload reports an error and does not replace the credentials in use with partial or empty values.
- An admin calls the existing `registerSystemAccount` API for `AWS`: if no row exists, the insert stores the submitted credentials for compatibility with the legacy schema and release. While rollback remains possible, supply an active key that can read the old-format AWS secret, not placeholders. If the row already exists, only metadata changes; submitted credentials neither replace nor validate the stored rollback key. This release uses the secret in both cases (the API itself changes in HPCDATAMGM-2266).
- An `HPC_SYSTEM_ACCOUNT` row with system `TRINO` is added by mistake: it is not used for Trino's connection; Trino's credentials still come only from its secret.
- Long-running transfers in flight when the AWS key is rotated keep the credentials they started with until the next reload; the old key must remain valid in AWS until the apps have reloaded, in-flight transfers have finished, and presigned upload and download URLs already issued with the old key have expired (the longest configured URL expiration, e.g. the S3 configuration's `UPLOAD_REQUEST_URL_EXPIRATION` hours, after the last app reload) or been replaced. *Added by spec:* until the rollback window closes, the old key must also stay valid while it is the key stored in the `AWS` row (the previous release reads its old-format secret with it, and the new release no longer refreshes the row).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: When `hpc.dao.trino.available=true`, each of the 3 apps (API server, scheduler, scheduler-migration) MUST obtain the Trino username and password only from the secrets store and use them to connect to Trino. (Jira AC 1)
- **FR-002**: When the `AWS` row exists in `HPC_SYSTEM_ACCOUNT`, each app MUST obtain the AWS S3 archive access key and secret key only from the secrets store, and MUST take the account's non-credential attributes (system, data transfer type, classifier) from that row. (Jira AC 1)
- **FR-003**: The system MUST compute each secret's name from the environment prefix and the system's `HpcIntegratedSystem` value (`TRINO`, `AWS`). Secret names or references MUST NOT be configured in properties or stored in the DB. Adding a system's credentials MUST require only creating its secret under the computed name. (Jira AC 2)
- **FR-004**: The naming convention MUST allow a per-row discriminator to be appended after the `HpcIntegratedSystem` value, for systems with several rows sharing one value (used by HPCDATAMGM-2265 for Globus pooled accounts). This story delivers no discriminator values.
- **FR-005**: `HpcIntegratedSystem` MUST gain a `TRINO` value, used only to locate Trino's credentials secret.
- **FR-006**: Every system account secret MUST be read in one standard format, a JSON object with exactly two string keys, `username` and `password`, by the same generic code for all systems, with no per-system key names. Values MUST be used verbatim. For AWS, `username` is the access key ID and `password` the secret access key; that mapping is made by the code that connects to the system, not in the secret. (Jira AC 3)
- **FR-007**: Each app MUST read only secrets under its own environment prefix. Environments configured with the same prefix MUST read the same secrets. (Jira AC 4)
- **FR-008**: When credentials are reloaded, the apps MUST use the credentials currently in the secrets store, with no DB or properties change, and MUST NOT write credentials to `HPC_SYSTEM_ACCOUNT`. (Jira AC 5)
- **FR-009**: When `hpc.dao.trino.available=false`, the apps MUST NOT read the Trino secret or attempt a Trino connection, and MUST start normally whether or not a Trino secret exists. (Jira AC 6)
- **FR-010**: When no `AWS` row exists, the apps MUST treat the AWS archive account as not configured, MUST NOT read the AWS secret, and MUST start normally whether or not an AWS secret exists. (Jira AC 7)
- **FR-011**: When Trino is enabled or the `AWS` row exists and the corresponding secret is missing, unreadable, not in the standard format (including a missing, empty or blank `username` or `password`, or the `< Configure Me >` placeholder of the bundled properties), or the secrets store is unreachable, the app MUST fail to start with an error that names the system, the secret and, where applicable, the field. A secret with a key other than `username` and `password` is not in the standard format; the error gives the number of unexpected keys but not their names, because a mis-provisioned key may itself be a secret (FR-012, TN-013). (Jira AC 8)
- **FR-012**: Credential values MUST NOT appear in any log entry, error message or API response, including on failure. (Jira AC 8)
- **FR-013**: The apps MUST ignore the `USERNAME` and `PASSWORD` columns of the `AWS` row, whatever they contain, and MUST work the same whether or not those columns have been made nullable or cleared. Updating an existing AWS account MUST preserve those legacy credential columns for rollback; update only the row's metadata. (Jira AC 9)
- **FR-014**: `HPC_SYSTEM_ACCOUNT` rows for other systems MUST keep working from their DB credentials as today. (Jira AC 9)
- **FR-015**: There MUST be no fallback to properties or the DB for the Trino or AWS credentials. (Jira AC 1, AC 9)
- **FR-016**: The properties files of the 3 apps MUST contain no Trino credential values, no secrets-store credential, and no `hpc.service.systemAccount.aws.useSecretsManager` or `hpc.service.systemAccount.aws.secretName`; the apps MUST NOT require them. `hpc.dao.trino.available` and Trino's connection settings remain. (Jira AC 10)
- **FR-017**: The apps MUST access the secrets store with a secrets-store read identity that is separate from the AWS S3 archive account and is not stored in properties or the DB. (Jira AC 10)
- **FR-018**: Access to the secrets store MUST be reusable by later stories (HPCDATAMGM-2257, HPCDATAMGM-2258, HPCDATAMGM-2263, HPCDATAMGM-2265), and the secrets store MUST be replaceable by another store by adding a new implementation and changing configuration only, with no change to the code that consumes credentials.

### Authorization *(mandatory)*

- Provisioning, rotating and deleting secrets: HPC-DME system administrators with access to the secrets store, outside the application; no HPC-DME user action or endpoint is added.
- Reading secrets: only the apps, through the secrets-store read identity, whose access is limited to the secrets under its environment's prefix. A secret outside that prefix is not readable and is treated as unreadable (FR-011).
- Existing endpoints keep their current authorization; this story changes no user-facing permission.

### Key Entities *(include if feature involves data)*

- **Secrets store**: The external store (AWS Secrets Manager) holding system account credentials; may be shared by several environments.
- **System account secret**: The credentials of one system (or, later, one row of a multi-row system) in the standard format: `username` and `password`, both strings. Its name is computed from the environment prefix, the `HpcIntegratedSystem` value and, later, an optional per-row discriminator.
- **Environment prefix**: A non-secret value identifying an environment or class of environments (e.g. DEV for DEV1 and DEV2); scopes which secrets an environment reads.
- **`HpcIntegratedSystem`**: Enum of integrated systems; gains `TRINO`. Its value is part of a secret's name.
- **System account (`HPC_SYSTEM_ACCOUNT` row)**: For `AWS`, still the source of whether the account is configured and of its data transfer type and classifier; its `USERNAME`/`PASSWORD` are no longer used for AWS.
- **Secrets-store read identity**: The identity the apps use to read the store, separate from any system account, limited to the environment's prefix.

### API Compatibility *(include if the REST API, CLI, or dm_* scripts change)*

- No endpoint, request or response changes. `HpcIntegratedSystem` is a shared domain type exposed by the system account DTOs; adding `TRINO` is an additive enum value. No deprecation.

### Client Impact *(mandatory)*

| Client | Impact |
|--------|--------|
| Web UI (`hpc-web`) | no change |
| CLI (`hpc-cli`) | no change |
| `dm_*` scripts (`utils/scripts`) | no change |

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In every environment after deployment, all 3 apps start and complete a Trino-backed operation and an AWS S3 archive upload and download, with 0 Trino or AWS credential values in properties files and with the `AWS` row's `USERNAME`/`PASSWORD` set to values that would not work.
- **SC-002**: 0 occurrences of Trino credential values, `hpc.service.systemAccount.aws.useSecretsManager` or `hpc.service.systemAccount.aws.secretName` in the deployed properties files of the 3 apps.
- **SC-003**: With two environment prefixes in one secrets store, 100% of app starts read only secrets under their own prefix; environments sharing a prefix read identical credentials.
- **SC-004**: After rotating the Trino or AWS credentials in the store, the new credentials are in use after the next reload with 0 properties or DB edits, and the `AWS` row in `HPC_SYSTEM_ACCOUNT` is unchanged.
- **SC-005**: Each failure case (missing secret, old format, missing, empty, blank or placeholder field, extra key, unreachable store, no read permission) prevents the app from starting in 100% of tests, with an error naming the system and secret (and field where applicable), and 0 credential values in logs or errors.
- **SC-006**: With Trino disabled, or with no `AWS` row, apps start in 100% of tests whether or not the corresponding secret exists, and the store is not queried for it.

## Operational Impact *(mandatory)*

- **Configuration**: If a new environment prefix property is introduced, set it in the properties files of all 3 apps in every environment (Jira OI 2). Remove the Trino credential entries, `hpc.service.systemAccount.aws.useSecretsManager` and `hpc.service.systemAccount.aws.secretName` from the properties files; keep `hpc.dao.trino.available` and the Trino connection settings (Jira OI 4).
- **Data migration**: No schema change or migration script is delivered. Optional: make `USERNAME` and `PASSWORD` in `HPC_SYSTEM_ACCOUNT` nullable; this is needed only before clearing any row's credentials, and is done once per environment; HPCDATAMGM-2258 and HPCDATAMGM-2265 rely on it for their optional clearing step (Jira OI 6). Optional (requires the previous step): clear `USERNAME` and `PASSWORD` on the AWS row in `HPC_SYSTEM_ACCOUNT` (Jira OI 7), only after every consumer that uses the row has migrated and the rollback window has closed (the previous release reads its old-format secret with the row's credentials).
- **Infrastructure**: Per environment, before deploying: establish the secrets-store read identity with read access limited to the secrets under that environment's prefix, and configure the servers running the 3 apps to use it (Jira OI 1). Create the Trino and AWS archive credentials secrets in the standard format (`username`, `password`), named per the convention (environment prefix plus `HpcIntegratedSystem` value). For AWS, `username` is the access key ID and `password` the current (decrypted) secret access key. The existing `trino` secret and AWS secret (`hpc.service.systemAccount.aws.secretName`) use the old per-system keys and are not read after deployment; the previous release still needs them for a rollback, so keep them, valid and current, until every consumer that uses them has migrated and the rollback window has closed, and only then delete them (Jira OI 3; *refined by spec:* Jira says after verification). *Added by spec:* the existing AWS IAM key rotation automation (`doc/development/AWS IAM Key Rotation.docx`) writes the old AWS secret in the old format; before the next scheduled rotation after deployment, it must write the new AWS secret in the standard format (or rotation must be done manually), otherwise the apps keep a key that rotation deactivates.
- **Deployment**: Deploy all 3 apps (API server, scheduler, scheduler-migration) and verify that Trino and the AWS archive work (Jira OI 5). The Infrastructure and Configuration steps must be completed before deployment; no ordering between the 3 apps is required.

## Documentation Impact *(mandatory)*

| Document | Update needed |
|----------|---------------|
| `doc/guides/HPC_API_Specification.docx` | no |
| `doc/guides/HPC_User_Guide.docx` / `*GettingStarted.docx` | no |
| `doc/development/HPC_Admin_Guide.docx` / deployment docs | yes - secrets store setup: read identity and its prefix-scoped access, secret naming convention, standard secret format, provisioning and rotating the Trino and AWS secrets, removed properties; `doc/development/AWS IAM Key Rotation.docx` for the new AWS secret name and format |

## Assumptions

- Credentials are loaded when each app starts and whenever the system accounts are reloaded today (after a system account is registered). No new periodic refresh is added; picking up rotated credentials requires a restart or an existing reload.
- Whether an existing property can serve as the environment prefix, or a new non-secret property is added to all 3 properties files, is decided in the plan (TN-006).
- The secrets-store read identity is provided by the server environment (e.g. the host's cloud role or the store's default credential mechanism), not by HPC-DME configuration.
- Secret values are stored in plain form in the secrets store (protected by the store), not encrypted by HPC-DME code as `PASSWORD` is in the DB.
- "Exactly two string keys" (TN-007) is enforced: a secret with other keys is invalid, so old-format and mis-provisioned secrets (e.g. ones that still hold non-secret settings such as a Trino host) are caught at startup. Only the standard key names (`username`, `password`) may appear in errors; unexpected key names and values never do. The standard format can be extended later with further secret keys (TN-013).
- This story supersedes the Trino secret reading added behind `hpc.service.systemAccount.aws.useSecretsManager` by HPCDATAMGM-2255.
- Rolling back to the previous release requires the old properties, the old secrets and the `AWS` row's credentials, all still valid. They are therefore kept until every consumer has migrated and the rollback window has closed (Jira OI 3 says after verification; the rollback window extends it). During that window, a rotation must keep the legacy credentials usable: keep the old Trino credential valid or update the `trino` secret too. Keep the key actually stored in the `AWS` row active and authorized to read the old-format AWS secret, even after updating both secret formats. Resubmitting the rotated key through `registerSystemAccount` does not replace the stored key. If the stored key cannot be kept usable, defer the rotation.
- Environment prefixes in use are expected to follow environment classes (e.g. DEV for DEV1 and DEV2, UAT for UAT1 and UAT2, PROD).

## Tech Notes

- **TN-001**: No fallback to properties or the DB. The apps never read the Trino or AWS credentials from properties or `HPC_SYSTEM_ACCOUNT`.
- **TN-002**: For consistency, a new `TRINO` value is added to the `HpcIntegratedSystem` enum. It is used only to locate Trino's credentials secret, the same way as for every system account. Trino gets no row in `HPC_SYSTEM_ACCOUNT`, and `hpc.dao.trino.available` stays the switch for whether Trino is used.
- **TN-003**: The `AWS` row stays in `HPC_SYSTEM_ACCOUNT` and remains the source of whether the AWS account is configured and of its non-credential attributes (system, data transfer type, classifier). Only its credentials move to the secrets store.
- **TN-004**: A secret's name is computed by code from an environment prefix and the `HpcIntegratedSystem` value, so several environments can share one store without collision. Secret names are never configured or stored: there are no properties like `hpc.service.systemAccount.aws.secretName`, and no secret name or reference in the DB. Adding a system therefore needs only its secret created under the computed name. HPCDATAMGM-2257, HPCDATAMGM-2258, HPCDATAMGM-2263 and HPCDATAMGM-2265 reuse this convention.
- **TN-005**: The naming convention is designed to be extended for systems with several rows sharing one `HpcIntegratedSystem` value, by adding a per-row discriminator after that value. HPCDATAMGM-2265 uses this extension so each Globus pooled account, where many rows share `GLOBUS`, has its own secret. This story delivers only the extensible convention; HPCDATAMGM-2265 defines the discriminator.
- **TN-006**: The environment prefix comes from an existing property that identifies an environment or a class of environments (e.g. DEV for DEV1 and DEV2, UAT for UAT1 and UAT2), if one exists. Otherwise a new, non-secret property is added to all 3 properties files and used as the prefix. Environments with the same prefix share the same secrets.
- **TN-007**: Every system account secret uses one standard format: a JSON object with exactly two string keys, `username` and `password`, holding only the credentials. Values are stored verbatim, which also covers large values such as key files. Mapping them to a system's native fields (e.g. AWS access key ID and secret access key) is done by the code that connects to that system, not in the secret. HPCDATAMGM-2257, HPCDATAMGM-2258 and HPCDATAMGM-2265 reuse this format.
- **TN-008**: The identity used to read the secrets store (secrets-store read identity) is separate from the S3 archive account and is not stored in properties or the DB.
- **TN-009**: The secrets store is AWS Secrets Manager. It must be replaceable by another secrets store (e.g., HashiCorp Vault) by adding a new implementation and changing configuration only, with no changes to the code that consumes the credentials.
- **TN-010**: AWS Secrets Manager is accessed with AWS SDK v2. The AWS SDK v1 Secrets Manager client and its dependency (`aws-java-sdk-secretsmanager`) are removed.
- **TN-011**: Module layering is preserved: the persistence layer that opens the Trino connection does not call up into application services.
- **TN-012**: No schema change is delivered by this story. The apps work the same whether or not the optional operational steps (making `USERNAME` and `PASSWORD` nullable, clearing them on migrated rows) have been done. The columns are dropped in HPCDATAMGM-2266.
- **TN-013** *(added in spec)*: The secrets store holds only true secrets, never non-secret configuration data (such as hosts, ports, URLs, pool sizes or timezones), which stays in properties or the DB. When a later story needs additional secrets for a system, the standard format may be extended with keys beyond `username` and `password`, as part of that story. Until then, a secret with any key other than `username` and `password` is invalid (FR-011).
