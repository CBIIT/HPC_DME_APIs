# Contract: `HpcSecretsProxy` and `HpcTrinoConnectionDAO`

Internal Java contracts (no REST change). See [research.md](../research.md) D1, D2, D4, D6.

## `gov.nih.nci.hpc.integration.HpcSecretsProxy` (hpc-integration-api)

```java
HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system) throws HpcException;
HpcIntegratedSystemAccount getSystemAccountCredentials(HpcIntegratedSystem system, String discriminator)
        throws HpcException;
```

| Aspect | Contract |
|--------|----------|
| Input | `system` non-null; `discriminator` non-blank, letters, digits and `_+=.@-` only, no `/` (overload only). Invalid → `INVALID_REQUEST_INPUT` |
| Output | New `HpcIntegratedSystemAccount` with `username`, `password` (verbatim), `integratedSystem = system`; never null |
| Name | Built by the implementation per [secret-format-and-naming.md](./secret-format-and-naming.md) |
| Errors | `HpcException` with `SPRING_CONFIGURATION_ERROR` for not found, access denied, store unreachable or host AWS credentials not loadable / SDK error, no `SecretString`, invalid JSON, non-object, missing/empty/non-string `username` or `password`, extra key |
| Error message | Contains system, secret name and (where applicable) key name; never a value; never the SDK/Jackson message text |
| Logging | Info/debug with the secret name and, on a read, its version ID only (`Read secret <name> (version <id>)`); never values |
| Thread safety | Safe for concurrent calls (SDK v2 client is thread-safe) |
| Implementations | `gov.nih.nci.hpc.integration.aws.secretsmanager.impl.HpcSecretsProxyImpl` (AWS Secrets Manager, SDK v2, `DefaultCredentialsProvider`). A future store = new class, same interface, change bean `hpcSecretsProxy`'s class |

Example messages (shape, not literal):
- `Secret DEV/AWS for system AWS was not found in the secrets store`
- `Secret DEV/TRINO for system TRINO has 1 unexpected key(s); only the keys username and password are allowed` (unexpected key names are never included: a key may itself be a secret)
- `Secret DEV/AWS for system AWS is missing key: password`
- `Secret DEV/AWS for system AWS has a non-string value for key: password`
- `Secret DEV/AWS for system AWS has an empty value for key: password`
- `Secret DEV/AWS for system AWS has a blank value for key: username`
- `Secret DEV/AWS for system AWS has the placeholder value < Configure Me > for key: password`

## `gov.nih.nci.hpc.dao.HpcTrinoConnectionDAO` (hpc-dao-api)

```java
void testConnection(String username, String password) throws HpcException;
void applyCredentials(String username, String password);
```

| Aspect | Contract |
|--------|----------|
| Behaviour | `testConnection`: run a `SELECT 1` test query with a 30 s timeout on a separate connection (the Trino driver connects lazily); the pool is not changed. `applyCredentials` (synchronized, can't fail; called only with tested credentials, after the registration commit): if the pool already uses the credentials, nothing changes; otherwise a new pool with them (connecting on first use) replaces the old one, which is closed (borrowed connections close when returned) |
| Errors | `testConnection`: `HpcException(DATABASE_ERROR, HpcIntegratedSystem.VAST)`; message without credential values, no driver exception as cause |
| Caller | `HpcSystemAccountLocator` only, when `hpc.dao.trino.available=true` |
| Implementation | `gov.nih.nci.hpc.dao.trino.impl.HpcTrinoConnectionDAOImpl`, bean `hpcTrinoConnectionDAO` |
