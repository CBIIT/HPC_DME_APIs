# Data Model: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

There is no Oracle schema change and no re-encryption. The entities below are external (the secrets
store), domain types (one new enum value, one new type, one new enum) and in-memory startup state.

## Standard secret format (extended)

The HPCDATAMGM-2256 format gains an optional third string field, `key` (TN-003, FR-007). Each system
requires **exactly** its own fields (FR-008):

| System (`HpcIntegratedSystem`) | Secret name | Required fields | Used for |
|---|---|---|---|
| `ORACLE` | `<prefix>/ORACLE` | `username`, `password`, `key` | Oracle pool login; `key` = Oracle encryption key (AES, used verbatim via `key.getBytes()`) |
| `LDAP` | `<prefix>/LDAP` | `username`, `password` | LDAP service account for directory lookups |
| `JWT` | `<prefix>/JWT` | `key` | JWT HS256 signing key (Base64 string, used verbatim) |
| `TRINO` | `<prefix>/TRINO` | `username`, `password` | Unchanged (HPCDATAMGM-2256) |
| `AWS` | `<prefix>/AWS` | `username`, `password` | Unchanged (HPCDATAMGM-2256) |

Validation: any failure → `HpcException` `SPRING_CONFIGURATION_ERROR`. The message names the system,
the secret and, for a missing or invalid field, the field. It never includes a value or an
unexpected field name.
- The secret exists, is readable and has a `SecretString`.
- The `SecretString` is valid JSON, has no duplicate keys, and is a JSON object.
- The field set equals the required set exactly. Extra fields, including standard fields the system
  doesn't use, are counted but not named.
- Each required value is a JSON string that is not empty, blank or the `< Configure Me >` placeholder of the bundled properties, used verbatim (no trim and no decoding by the proxy).

Details: [contracts/secret-format.md](./contracts/secret-format.md).

## `HpcIntegratedSystem` (hpc-domain-types, `HpcUserTypes.xsd`)

+ `JWT` (additive). `ORACLE`, `LDAP` and `JWT` are used only to name secrets and have no
`HPC_SYSTEM_ACCOUNT` row (TN-005, FR-006). If an admin registers a row for one of them, it is ignored
for this purpose.

## `HpcSecretField` (new, hpc-domain-model, `HpcUser.xsd`)

An enum of the standard field names, whose `value()` is the JSON key: `username`, `password` and `key`.

## `HpcSystemSecret` (new, hpc-domain-model, `HpcUser.xsd`)

| Field | Type | Rule |
|---|---|---|
| `integratedSystem` | `HpcIntegratedSystem` | Always set to the requested system |
| `username` | string | Set if and only if requested |
| `password` | string | Set if and only if requested |
| `key` | string | Set if and only if requested |

It is used only in core code (integration-api and app-service-impl), never in DTOs. Its generated
`toString()` prints the values, so it is never logged or put into a message (research D5).

## Startup state (per app, in memory)

```text
NOT_LOADED
     │ Read ORACLE, LDAP and JWT; validate JWT key (failure → STARTUP_FAILED)
     ▼
SECRETS_READ
     │ Set encryptor key → validate and close a direct connection → apply pool credentials
     │ Bad key or connection failure → STARTUP_FAILED; pool stays closed
     ▼
ORACLE_APPLIED
     │ Apply LDAP service account credentials; keep JWT key
     ▼
LOADED ──► locators reload, schedulers init, requests served
```

| Component | Before `connect`/set | After |
|---|---|---|
| `HpcOracleDataSource` | `getConnection()` throws `SQLException` ("Oracle credentials have not been applied") | dbcp2 pool with the secret's credentials |
| `HpcEncryptor` | `encrypt`/`decrypt` throw `IllegalStateException` | AES ciphers from the `key` bytes; cleared again (`clearKey`) if the test connection fails |
| `HpcLdapAuthenticationProxyImpl` | Service lookups throw `HpcException` | `environment` holds the service principal and credentials |
| `HpcSecretsLoader` | `getJwtSigningKey()` throws `HpcException` (`UNEXPECTED_ERROR`, "not been loaded"); unreachable in practice, since dependents are created after `load` | Holds the JWT key |

These transitions happen once per app start. `load()` and `connect()` reject a second call, even
after a failed first call (the message says to restart, not that the values were applied), and no
reload path re-reads the secrets or changes this state (FR-016). A changed value is picked up only by
a restart.
