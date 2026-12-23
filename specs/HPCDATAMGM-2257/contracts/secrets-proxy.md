# Contract: `HpcSecretsProxy.getSecret`, `HpcOracleConnectionDAO`, LDAP service account, startup loader

These are internal Java contracts; there is no REST change. See [research.md](../research.md) D1–D7.

## `gov.nih.nci.hpc.integration.HpcSecretsProxy` (hpc-integration-api), extended

```java
// New
HpcSystemSecret getSecret(HpcIntegratedSystem system, List<HpcSecretField> fields) throws HpcException;

// Unchanged (HPCDATAMGM-2256); now delegate to the same generic read with [USERNAME, PASSWORD]
HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system) throws HpcException;
HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system, String discriminator)
        throws HpcException;
```

| Aspect | `getSecret` contract |
|--------|----------------------|
| Input | `system` is non-null. `fields` is non-null, non-empty and has no duplicates. Otherwise → `INVALID_REQUEST_INPUT` and the store is not read |
| Name | `<prefix>/<system.value()>` ([secret-format.md](./secret-format.md)) |
| Output | A new `HpcSystemSecret` with `integratedSystem = system`. Each requested field is set verbatim; the others are `null`. Never null |
| Errors | `SPRING_CONFIGURATION_ERROR`, as in HPCDATAMGM-2256 (not found, access denied, unreachable, no `SecretString`, invalid JSON, duplicate key, not an object). Also: a requested field missing, empty, blank, the `< Configure Me >` placeholder or not a string (named); fields not requested (counted, not named) |
| Error message | Names the system, the secret and, where applicable, the field. Never a value or an unrequested field name. Never the SDK or Jackson message text. Extra fields: "has N unexpected key(s); only the keys <f1>[, <f2>] and <fn> are allowed" |
| Logging | Info "Read secret <name> (version <id>)" only; never values |
| Compatibility | AWS and Trino results, messages and tests are unchanged (FR-015) |

Callers and their field lists (TN-003, FR-008):

| Caller | System | Fields |
|--------|--------|--------|
| `HpcSecretsLoader` | `ORACLE` | `USERNAME, PASSWORD, KEY` |
| `HpcSecretsLoader` | `LDAP` | `USERNAME, PASSWORD` |
| `HpcSecretsLoader` | `JWT` | `KEY` |
| `HpcSystemAccountLocator` (unchanged, via `getSystemAccountCredentials`) | `AWS`, `TRINO` | `USERNAME, PASSWORD` |

## `gov.nih.nci.hpc.dao.HpcOracleConnectionDAO` (hpc-dao-api), new

```java
void connect(String username, String password, String encryptionKey) throws HpcException;
```

| Aspect | Contract |
|--------|----------|
| Implementation | `dao.oracle.impl.HpcOracleConnectionDAOImpl`, bean `hpcOracleConnectionDAO` |
| Preconditions | Called at startup, before any DB access. Empty arguments are rejected before consuming the one-time attempt and may be corrected and retried. After non-empty arguments pass validation, a second call → `UNEXPECTED_ERROR` "connect() was already called (a previous attempt succeeded or failed); restart the application", including after key or connection validation fails |
| Input | All 3 arguments non-empty. Otherwise → `INVALID_REQUEST_INPUT` naming the argument, not its value |
| Effect | (1) `HpcEncryptor.setKey(encryptionKey)`; (2) test one connection via the registered JDBC driver directly, outside the pool, opened and validated within 30 seconds (`isValid(30)`, closed; on a daemon thread); (3) only after the test succeeds, call `HpcOracleDataSource.applyCredentials(username, password)` to open the pool. The direct call uses `oracle.net.CONNECT_TIMEOUT` and `oracle.net.OUTBOUND_CONNECT_TIMEOUT` of 30 seconds; keeping it outside dbcp2 avoids blocking the pool's initialization lock if the driver stalls |
| Errors | Key rejected by AES → `SPRING_CONFIGURATION_ERROR` "Invalid Oracle encryption key (AES requires 16, 24 or 32 bytes)"; the pool remains closed. Connection fails → `DATABASE_ERROR` / `ORACLE` "Failed to connect to the Oracle DB with the credentials from the secrets store", with no driver text; no connection within 30 seconds → `DATABASE_ERROR` / `ORACLE` "Timed out after 30 seconds connecting to the Oracle DB with the credentials from the secrets store". If the direct connection fails after the key was set, credentials are revoked and the key is cleared (`HpcEncryptor.clearKey`), so the pool and encryptor stay fail-closed. The SQL state, error code and class chain are logged through `HpcSqlExceptionDiagnostics` (hpc-common) |
| Thread-safety | `synchronized` |

## `HpcOracleDataSource` (hpc-dao-impl, `dao.oracle.impl`), new

A subclass of dbcp2 `BasicDataSource`. `HpcOracleConnectionDAOImpl` calls
`applyCredentials(username, password)` (package-private) only after a bounded direct-driver
connection test succeeds. Until then `getConnection()` and `getConnection(String, String)` throw
`SQLException("Oracle credentials have not been applied")`. Everything else is inherited.

## `HpcEncryptor` (hpc-dao-impl, `dao.oracle.impl`), changed

- It has a no-argument constructor, and `setKey(String key) throws HpcException` (package-private) builds
  the AES ciphers from `key.getBytes()`, as the old constructor did.
- `clearKey()` (package-private) removes the ciphers again; `HpcOracleConnectionDAOImpl` calls it when
  the startup fails after the key was set.
- `encrypt`/`decrypt` throw `IllegalStateException("Oracle encryption key has not been applied")` if
  no key has been set or it was cleared. Otherwise they behave as before.

## `gov.nih.nci.hpc.integration.HpcLdapAuthenticationProxy` (hpc-integration-api), extended

```java
void setServiceAccountCredentials(String username, String password) throws HpcException;
```

| Aspect | Contract |
|--------|----------|
| Input | Both values non-empty. Otherwise → `INVALID_REQUEST_INPUT` naming the argument |
| Effect | Sets `SECURITY_PRINCIPAL`/`SECURITY_CREDENTIALS` in the proxy's JNDI environment. Makes no bind |
| Before it is called | `getUserFirstLastName`, `getDistinguishedName` and `getNihSac` → `UNEXPECTED_ERROR` "LDAP service account credentials have not been applied". `authenticate` fails the same way: it first looks up the user's DN with the service account (its final bind uses the user's own credentials) |
| Constructor | `HpcLdapAuthenticationProxyImpl` drops the `username` and `password` arguments (10 → 8) |

## `HpcSecretsLoader` (hpc-app-service-impl, `service.impl`), new

| Aspect | Contract |
|--------|----------|
| Bean | `hpcSecretsLoader`, `init-method="load"`, declared first in `hpc-app-service-beans-configuration.xml`. `depends-on` it: the 3 locators and the 2 scheduler task beans |
| `load()` | Reads the `ORACLE`, `LDAP` and `JWT` secrets (all before applying any), then `oracleConnectionDAO.connect(...)`, then `ldapAuthenticationProxy.setServiceAccountCredentials(...)`, then keeps the JWT key. Any `HpcException` propagates and fails the Spring context. A second call → `UNEXPECTED_ERROR` "load() was already called (a previous attempt succeeded or failed); restart the application", also after a failed first call |
| `getJwtSigningKey()` | Package-private. Used only by `HpcSecurityServiceImpl` (sign and parse, unchanged jjwt `String` overloads) |
| Reload | None. `HpcSystemAccountLocator.reload()` does not call it (FR-016) |
| Logging | Info "Startup secrets applied: ORACLE, LDAP, JWT", with no values |
