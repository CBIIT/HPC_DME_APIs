# Feature Specification: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store

**Jira**: [HPCDATAMGM-2257](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2257)

**Feature Branch**: `features/HPCDATAMGM-2257`

**Target Release**: `releases/3.33.0`

**Created**: 2026-12-18

**Status**: Draft

**Input**: User description: "HPCDATAMGM-2257" (Jira user story "Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store")

**Related**: Blocked by HPCDATAMGM-2256 (secrets access, naming convention, standard secret format; spec `specs/HPCDATAMGM-2256/`). Blocks HPCDATAMGM-2258 (reuses the `key` field for the iRODS user key). Related: HPCDATAMGM-2265 (Globus pooled accounts).

## Background *(mandatory)*

These values are stored in plain text in the properties files of the 3 apps (API server, scheduler, scheduler-migration):

- Oracle credentials: `hpc.dao.oracle.username` and `hpc.dao.oracle.password`, used by the `hpcOracleDataSource` bean together with the non-secret `hpc.dao.oracle.host`, `hpc.dao.oracle.port`, `hpc.dao.oracle.dbName`, `hpc.dao.oracle.url` and `hpc.dao.oracle.maxActive`.
- LDAP credentials: `hpc.integration.ldap.username` and `hpc.integration.ldap.password`, used together with the non-secret `hpc.integration.ldap.URL`, `hpc.integration.ldap.base` and filter properties.
- JWT signing key: `hpc.service.security.authenticationTokenSignatureKey`. `HpcSecurityServiceImpl` uses it to sign (HS256) and validate the JWT tokens HPC-DME issues to users.
- Oracle encryption key: `hpc.dao.oracle.encryptor.key`, used by `HpcEncryptor` (`hpcOracleEncryptor` bean) to encrypt and decrypt sensitive values HPC-DME stores in the Oracle DB (e.g. system account credentials, user, download, registration and event data).

Oracle and LDAP are always used: neither has an on/off switch or a row in `HPC_SYSTEM_ACCOUNT`. `HpcIntegratedSystem` (`HpcUserTypes.xsd`) has `ORACLE` and `LDAP` values, and none for the JWT signing key. The standard secret format from HPCDATAMGM-2256 holds only `username` and `password`. Existing tokens are signed with the current JWT signing key, and existing DB values are encrypted with the current Oracle encryption key.

HPCDATAMGM-2256 delivered the secrets access, the secret naming convention (environment prefix, `hpc.integration.secrets.environmentPrefix`, plus `HpcIntegratedSystem` value) and the standard secret format, and moved the Trino and AWS S3 archive credentials to the secrets store. The values above are the next secrets still held in properties files.

## Scope *(mandatory)*

### In Scope

- Oracle and LDAP credentials (username, password)
- The JWT signing key and the Oracle encryption key
- The `JWT` value in the `HpcIntegratedSystem` enum
- An optional `key` field in the standard secret format, reused by HPCDATAMGM-2258 for the iRODS user key
- Removal of `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password`, `hpc.service.security.authenticationTokenSignatureKey` and `hpc.dao.oracle.encryptor.key` from the properties files
- All 3 apps (API server, scheduler, scheduler-migration); all environments

### Out of Scope

- The iRODS user key and the `HPC_SYSTEM_ACCOUNT` systems, including the iRODS admin account (HPCDATAMGM-2258)
- Globus pooled accounts (HPCDATAMGM-2265)
- Trino and AWS S3 archive credentials, and the secrets access, naming convention and base secret format (HPCDATAMGM-2256)
- Oracle and LDAP non-secret settings (host, port, DB name, URL, pool size, LDAP URL, base, filters), which stay in properties
- Rotating the JWT signing key or the Oracle encryption key, or re-encrypting existing data

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Apps get Oracle and LDAP credentials and the JWT and Oracle encryption keys only from the secrets store (Priority: P1)

As an HPC-DME system administrator, I want the Oracle and LDAP credentials, the JWT signing key and the Oracle encryption key to come only from the secrets store, so that these secrets no longer live in the properties files of the API server, scheduler and scheduler-migration. Each app locates the `ORACLE`, `LDAP` and `JWT` secrets by its environment prefix and the system's `HpcIntegratedSystem` value, reads them with the same generic code used for the Trino and AWS secrets, and uses them to connect to Oracle and LDAP, to encrypt and decrypt DB values, and (API server) to issue and validate JWT tokens. Users of every client (REST API, web UI, CLI, `dm_*` scripts) and the scheduler see no change.

**Why this priority**: This is the core outcome of the story and removes the most sensitive secrets left in properties files. HPCDATAMGM-2258 depends on it.

**Independent Test**: In a DEV environment with the `ORACLE`, `LDAP` and `JWT` secrets provisioned under the environment's prefix and none of the removed properties in the properties files, start all 3 apps, log in with LDAP credentials through the API server, obtain a token and call an endpoint with it, register and read back data that uses encrypted DB values, and let a scheduled task run; all succeed.

**Acceptance Scenarios**:

1. **Given** the `ORACLE`, `LDAP` and `JWT` secrets are provisioned, **When** each of the 3 apps (API server, scheduler, scheduler-migration) starts, **Then** it connects to Oracle and LDAP with credentials from the secrets store, reads and writes encrypted DB values with the Oracle encryption key from the secrets store, and the API server issues and validates JWT tokens with the signing key from the secrets store. (Jira AC 1)
2. **Given** Oracle, LDAP or the JWT signing key, **When** an app loads its secret, **Then** the app derives the secret name from the environment prefix and the `HpcIntegratedSystem` value (`ORACLE`, `LDAP` or `JWT`), per the HPCDATAMGM-2256 naming convention, with no secret name or reference stored in the DB or in properties. (Jira AC 2)
3. **Given** the `ORACLE` secret holds `username`, `password` and `key`, the `LDAP` secret holds `username` and `password`, and the `JWT` secret holds only `key`, **When** an app loads them, **Then** all are read by the same generic code as the HPCDATAMGM-2256 secrets, and the Trino and AWS secrets, which have no `key` field, keep working unchanged. (Jira AC 5)
4. **Given** a deployed environment, **When** its properties files are inspected, **Then** they contain none of `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password`, `hpc.service.security.authenticationTokenSignatureKey` or `hpc.dao.oracle.encryptor.key`, and the Oracle and LDAP non-secret settings are unchanged. (Jira AC 7)

---

### User Story 2 - Existing tokens and encrypted data keep working after the move (Priority: P2)

As an HPC-DME user or system administrator, I want JWT tokens issued before the deployment to keep being accepted, and DB values encrypted before the deployment to keep decrypting, so that moving the keys to the secrets store is invisible to users, scripts and pipelines and causes no data loss.

**Why this priority**: Continuity is required for the release to be safe, but it is verified on top of User Story 1 and depends on the operational step of copying the current key values exactly.

**Independent Test**: Before deployment, obtain a JWT token from the API server and note several encrypted DB values (e.g. a system account credential, a download task record). Deploy with the secrets holding the copied key values, then call an endpoint with the old token and read the encrypted values through the features that use them; the token is accepted and the values decrypt correctly.

**Acceptance Scenarios**:

1. **Given** a user holds a JWT token issued before the deployment, **When** they use it after the deployment, **Then** it is accepted. (Jira AC 3)
2. **Given** values encrypted in the DB before the deployment, **When** an app reads them after the deployment, **Then** they decrypt correctly. (Jira AC 4)
3. **Given** values encrypted by one app after the deployment, **When** another of the 3 apps reads them, **Then** they decrypt correctly, because all 3 apps read the same `ORACLE` secret. (Jira AC 1, AC 4)

---

### User Story 3 - Apps refuse to start without valid secrets and fail clearly (Priority: P2)

As an HPC-DME system administrator, I want each app to refuse to start, with a clear error that never contains a secret value, when any of the `ORACLE`, `LDAP` or `JWT` secrets is missing, unreadable or incomplete, or the secrets store is unreachable, so that misconfiguration is caught at deployment and no DB read, scheduled task or request ever runs with a missing or placeholder credential or key.

**Why this priority**: Oracle, LDAP and the keys are always required, so a misconfigured secret must stop the app rather than corrupt or expose data; it builds on User Story 1.

**Independent Test**: Start an app with each failure configuration in the Edge Cases; check that it does not start, that no DB access, scheduled task or request ran, and that the error and logs name the system, secret or field but contain no value.

**Acceptance Scenarios**:

1. **Given** any of the `ORACLE`, `LDAP` or `JWT` secrets is missing or unreadable, or lacks a field its system needs (e.g. `key` in the `ORACLE` or `JWT` secret), or the secrets store is unreachable, **When** an app starts, **Then** it fails to start with an error that names the system, secret or field, and never a value. (Jira AC 6)
2. **Given** any of these failures, **When** the app fails to start, **Then** no DB read, scheduled task or request has run with a missing or placeholder credential or key. (Jira AC 6, TN-007)

---

### Edge Cases

- The `ORACLE`, `LDAP` or `JWT` secret does not exist under the computed name, the secrets-store read identity is not allowed to read it, or the store is unreachable: the app fails to start, naming the system and secret. (Jira AC 6)
- The `ORACLE` secret lacks `key`, `username` or `password`; the `LDAP` secret lacks `username` or `password`; the `JWT` secret lacks `key`; or a required field is empty, blank, the `< Configure Me >` placeholder or not a string: the app fails to start, naming the system, secret and field, never a value. (Jira AC 6)
- A secret holds a field its system does not use (e.g. a `JWT` secret with `username`, an `LDAP` secret with `key`, a Trino or AWS secret with `key`) or a field outside the standard format, or is not a JSON object: treated as not in the standard format; the app fails to start. Only standard field names may appear in the error; unexpected field names and all values never do. (Jira AC 5, AC 6)
- The removed properties are still present in a properties file (e.g. left behind after deployment): they are ignored; the values from the secrets store are used and there is no fallback. (TN-001)
- The `ORACLE` secret's `key` is well-formed but is not the value previously in `hpc.dao.oracle.encryptor.key`: existing encrypted values, including the `HPC_SYSTEM_ACCOUNT` credentials, cannot be decrypted, and the features that use them fail (decryption errors are logged, without values); the apps still start. Format checks cannot detect this; it is prevented by copying the current value exactly (Jira OI 2).
- The `JWT` secret's `key` is well-formed but is not the value previously in `hpc.service.security.authenticationTokenSignatureKey`: every token issued before the deployment is rejected and users must obtain new tokens. Format checks cannot detect this; it is prevented by copying the current value exactly (Jira OI 2).
- The current properties of the 3 apps hold different values for the JWT signing key or the Oracle encryption key: the deployment stops until the difference is resolved (Jira OI 1). After the move all 3 apps read one value from one secret, so they can no longer diverge.
- Wrong but well-formed Oracle credentials: the app cannot connect to Oracle and fails to start, as with wrong credentials today. Wrong but well-formed LDAP credentials: LDAP-based login fails, as today.
- The system accounts are reloaded while the app runs (e.g. after an admin registers a system account): the `ORACLE`, `LDAP` and `JWT` secrets are not re-read, and the Oracle and LDAP credentials and the keys in use are unchanged; the reload behaves as in HPCDATAMGM-2256.
- An admin registers an `HPC_SYSTEM_ACCOUNT` row with system `ORACLE`, `LDAP` or `JWT` through the existing admin API: it is not used for Oracle, LDAP or the JWT signing key; their values still come only from their secrets.
- Environments sharing one environment prefix (e.g. DEV1 and DEV2) read the same `ORACLE`, `LDAP` and `JWT` secrets, so they must use the same Oracle and LDAP accounts and the same keys; environments that do not must use different prefixes.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Each of the 3 apps (API server, scheduler, scheduler-migration) MUST obtain the Oracle username and password only from the `ORACLE` secret and use them to connect to Oracle. (Jira AC 1)
- **FR-002**: Each app MUST obtain the Oracle encryption key only from the `key` field of the `ORACLE` secret and use it to encrypt and decrypt the values HPC-DME stores encrypted in the Oracle DB. (Jira AC 1)
- **FR-003**: Each app MUST obtain the LDAP username and password only from the `LDAP` secret and use them to connect to LDAP. (Jira AC 1)
- **FR-004**: Each app MUST obtain the JWT signing key only from the `key` field of the `JWT` secret; the API server MUST issue and validate JWT tokens with it. (Jira AC 1)
- **FR-005**: The `ORACLE`, `LDAP` and `JWT` secret names MUST be derived by code from the environment prefix and the `HpcIntegratedSystem` value, per the HPCDATAMGM-2256 naming convention. Secret names or references MUST NOT be configured in properties or stored in the DB. (Jira AC 2)
- **FR-006**: `HpcIntegratedSystem` MUST gain a `JWT` value, used only to locate the JWT signing key's secret, with no row in `HPC_SYSTEM_ACCOUNT`. The existing `ORACLE` and `LDAP` values are used to locate their secrets, also with no row in `HPC_SYSTEM_ACCOUNT`.
- **FR-007**: The standard secret format MUST gain an optional third string field, `key`, for single-value keys. All secrets, including the `ORACLE`, `LDAP` and `JWT` secrets and the existing Trino and AWS secrets, MUST be read by the same generic code. (Jira AC 5)
- **FR-008**: Each system MUST require exactly the fields it uses: `ORACLE` `username`, `password` and `key`; `LDAP` `username` and `password`; `JWT` `key`; `TRINO` and `AWS` `username` and `password`, unchanged from HPCDATAMGM-2256. A secret with a missing, empty or blank required field, one holding the `< Configure Me >` placeholder, or with any other field, is not in the standard format for its system. (Jira AC 5, AC 6)
- **FR-009**: Secret values MUST be used verbatim, so that JWT tokens issued before the deployment are accepted and DB values encrypted before the deployment decrypt correctly when the secrets hold the values copied from the properties files. (Jira AC 3, AC 4)
- **FR-010**: Each app MUST apply the Oracle credentials and the Oracle encryption key at startup, before any DB access. No DB read, scheduled task or request may run with a missing or placeholder credential or key. (Jira AC 1, AC 6)
- **FR-011**: When any of the `ORACLE`, `LDAP` or `JWT` secrets is missing, unreadable or not in the standard format for its system (FR-008), or the secrets store is unreachable, the app MUST fail to start with an error that names the system, the secret and, where applicable, the field. (Jira AC 6)
- **FR-012**: Credential and key values MUST NOT appear in any log entry, error message or API response, including on failure. Field names outside the standard format MUST NOT appear either, since a mis-provisioned field name may itself be a secret. (Jira AC 6)
- **FR-013**: There MUST be no fallback to properties for the Oracle and LDAP credentials, the JWT signing key or the Oracle encryption key. (TN-001)
- **FR-014**: The properties files of the 3 apps MUST NOT contain `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password`, `hpc.service.security.authenticationTokenSignatureKey` or `hpc.dao.oracle.encryptor.key`, and the apps MUST NOT require them. The Oracle and LDAP non-secret settings MUST remain unchanged. (Jira AC 7)
- **FR-015**: The Trino and AWS secrets, which have no `key` field, MUST keep working unchanged. (Jira AC 5)
- **FR-016**: The `ORACLE`, `LDAP` and `JWT` secrets MUST be read only at app startup. A reload of the system accounts while an app runs (e.g. after an admin registers a system account) MUST NOT re-read them or change the Oracle or LDAP credentials or the keys in use.

### Authorization *(mandatory)*

- Provisioning and deleting the `ORACLE`, `LDAP` and `JWT` secrets: HPC-DME system administrators with access to the secrets store, outside the application; no HPC-DME user action or endpoint is added.
- Reading the secrets: only the apps, through the secrets-store read identity from HPCDATAMGM-2256, whose access is limited to the secrets under its environment's prefix.
- Existing endpoints keep their current authentication (LDAP, token) and authorization; this story changes no user-facing permission.

### Key Entities *(include if feature involves data)*

- **Standard secret format**: The HPCDATAMGM-2256 format (`username`, `password`), extended with an optional string field `key` for single-value keys. A secret holds only the fields its system uses.
- **`ORACLE` secret**: Oracle `username` and `password`, and the Oracle encryption key in `key`.
- **`LDAP` secret**: LDAP `username` and `password`.
- **`JWT` secret**: Only the JWT signing key in `key`.
- **`HpcIntegratedSystem`**: Enum of integrated systems; gains `JWT`. `ORACLE`, `LDAP` and `JWT` are used only to locate secrets and have no `HPC_SYSTEM_ACCOUNT` row.
- **JWT signing key**: The key that signs and validates the tokens HPC-DME issues to users; its value must not change in this story.
- **Oracle encryption key**: The key that encrypts and decrypts sensitive values in the Oracle DB, shared by all 3 apps; its value must not change in this story.

### API Compatibility *(include if the REST API, CLI, or dm_* scripts change)*

- No endpoint, request or response changes. `HpcIntegratedSystem` is a shared domain type exposed by the system account DTOs; adding `JWT` is an additive enum value. Tokens issued before the deployment remain valid. No deprecation.

### Client Impact *(mandatory)*

| Client | Impact |
|--------|--------|
| Web UI (`hpc-web`) | no change |
| CLI (`hpc-cli`) | no change |
| `dm_*` scripts (`utils/scripts`) | no change |

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In every environment after deployment, all 3 apps start, and an LDAP login, a request with a newly issued token, and a feature that reads and writes encrypted DB values all succeed, with 0 of the 6 removed properties in the properties files.
- **SC-002**: 100% of tokens issued before the deployment and still unexpired are accepted after it.
- **SC-003**: 100% of DB values encrypted before the deployment decrypt correctly after it, in all 3 apps.
- **SC-004**: Each failure case (missing secret, missing, empty, blank or placeholder required field, unexpected field, not a JSON object, no read permission, unreachable store) prevents the app from starting in 100% of tests, with an error naming the system and secret (and field where applicable), 0 secret values in logs or errors, and 0 DB reads, scheduled tasks or requests run before the failure.
- **SC-005**: The Trino and AWS archive features keep working with their existing secrets unchanged in 100% of regression tests.

## Operational Impact *(mandatory)*

- **Configuration**: Per environment, before deploying: check that `hpc.service.security.authenticationTokenSignatureKey` and `hpc.dao.oracle.encryptor.key` each have the same value in the properties files of all 3 apps. If they differ, stop and resolve it before continuing. The apps share one DB, so they must use one encryption key (Jira OI 1). Remove `hpc.dao.oracle.username`, `hpc.dao.oracle.password`, `hpc.integration.ldap.username`, `hpc.integration.ldap.password`, `hpc.service.security.authenticationTokenSignatureKey` and `hpc.dao.oracle.encryptor.key` from the properties files of the 3 apps (Jira OI 3). *Added by plan:* the WARs' bundled files drop them in this release; a host's external file keeps them until all its apps run this release and a rollback is no longer planned, because the previous release still reads them.
- **Data migration**: N/A. No schema change, and no re-encryption of existing data.
- **Infrastructure**: Create the `ORACLE`, `LDAP` and `JWT` secrets, named per the HPCDATAMGM-2256 convention (environment prefix plus `HpcIntegratedSystem` value). Copy the current values exactly; never generate new ones. A new JWT signing key would reject every token issued before the deployment. A new Oracle encryption key would leave every encrypted DB value unreadable, including the `HPC_SYSTEM_ACCOUNT` credentials, and the apps would fail. Copy: `ORACLE`: `username` ← `hpc.dao.oracle.username`, `password` ← `hpc.dao.oracle.password`, `key` ← `hpc.dao.oracle.encryptor.key`; `LDAP`: `username` ← `hpc.integration.ldap.username`, `password` ← `hpc.integration.ldap.password`; `JWT`: `key` ← `hpc.service.security.authenticationTokenSignatureKey` (Jira OI 2). *Added by spec:* the HPCDATAMGM-2256 secrets-store read identity and environment prefix must be in place; environments sharing a prefix must have the same values for all three secrets.
- **Deployment**: Deploy all 3 apps (API server, scheduler, scheduler-migration) and verify Oracle, LDAP, login with an existing and a new token, and reading encrypted data (Jira OI 4). HPCDATAMGM-2256 must be deployed first or in the same release; the Configuration check and Infrastructure step must be completed before deployment.

## Documentation Impact *(mandatory)*

| Document | Update needed |
|----------|---------------|
| `doc/guides/HPC_API_Specification.docx` | no |
| `doc/guides/HPC_User_Guide.docx` / `*GettingStarted.docx` | no |
| `doc/development/HPC_Admin_Guide.docx` / deployment docs | yes - secrets store setup: the `ORACLE`, `LDAP` and `JWT` secrets, the optional `key` field and the fields each system requires, copying the current values exactly, and the removed properties |

## Assumptions

- The secrets access, the environment prefix (`hpc.integration.secrets.environmentPrefix`), the secrets-store read identity and the naming convention delivered by HPCDATAMGM-2256 are reused unchanged.
- All 3 apps load all three secrets at startup, since all 3 apps hold all 6 properties today; a missing `ORACLE`, `LDAP` or `JWT` secret stops any of them (Jira AC 6).
- "A secret holds only the fields its system uses" (TN-003) is enforced, consistent with HPCDATAMGM-2256's strict format: a field the system does not use is invalid, so mis-provisioned secrets are caught at startup.
- The values are loaded only at startup (FR-016), so the Oracle connection pool is never restarted under running requests. Picking up a changed value requires a restart; rotation of the keys is out of scope.
- Format checks cannot tell whether a well-formed key is the right one; correctness of the copied values is ensured by the operational steps (Jira OI 1, OI 2).
- LDAP credentials are not required to be verified at startup beyond the secret format; wrong LDAP credentials surface when LDAP is used, as today.
- Every environment that runs the apps needs access to a secrets store holding these secrets, since there is no fallback to properties (TN-001). Local development environments are configured with secrets access and use the same secrets as DEV.
- Rolling back to the previous release requires the removed properties; the secrets can stay in place.

## Tech Notes

- **TN-001**: No fallback to properties.
- **TN-002**: Uses the secrets access, the naming convention and the standard secret format delivered in HPCDATAMGM-2256.
- **TN-003**: The standard secret format gains an optional third string field, `key`, for single-value keys. A secret holds only the fields its system uses, and the code for each system requires those fields. HPCDATAMGM-2258 reuses this field for the iRODS user key in the `IRODS` secret.
- **TN-004**: The `ORACLE` secret holds the Oracle `username` and `password` and the Oracle encryption key in `key`. The `LDAP` secret holds the LDAP `username` and `password`. The `JWT` secret holds only the JWT signing key in `key`.
- **TN-005**: A new `JWT` value is added to `HpcIntegratedSystem` for the JWT signing key's secret. Like `TRINO` (HPCDATAMGM-2256), it is used only to locate the secret and has no row in `HPC_SYSTEM_ACCOUNT`.
- **TN-006**: Module layering is preserved. The Oracle connection pool (`hpcOracleDataSource`) and the encryptor (`hpcOracleEncryptor`) belong to the persistence layer (`hpc-dao-impl`). They must not call up into the application or business services to get their secrets. Instead, a higher layer reads the `ORACLE` secret and passes the credentials and key down to the persistence layer, as is done for Trino in HPCDATAMGM-2256.
- **TN-007**: Unlike Trino, every other DB read depends on Oracle, including the encrypted `HPC_SYSTEM_ACCOUNT` rows that HPCDATAMGM-2256 and HPCDATAMGM-2258 load. So, for the solution to work, each app must apply the Oracle credentials and the Oracle encryption key at startup, before any DB access. No DB read, scheduled task or request may run with a missing or placeholder key.
