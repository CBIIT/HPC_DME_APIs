# Research: Oracle and LDAP credentials, JWT signing key and Oracle encryption key served only from the secrets store

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md) | **Jira**: [HPCDATAMGM-2257](https://tracker.nci.nih.gov/browse/HPCDATAMGM-2257)

No `NEEDS CLARIFICATION` remained in the spec or the Technical Context. The user confirmed the spec's
added items on 2026-12-18: unexpected fields are rejected, environments sharing a prefix share the
secrets, local environments use the DEV secrets, and the three secrets are read at startup only. The
decisions below resolve the design choices the spec leaves to the plan (TN-003, TN-006, TN-007, FR-010,
FR-016) and record the current-code findings they rest on.

## Current state (as found on `features/HPCDATAMGM-2257`, based on HPCDATAMGM-2256)

- **Properties**: each of the 3 properties files (`hpc-server.properties`, `hpc-scheduler.properties`,
  `hpc-scheduler-migration.properties`) holds all 6 values to be removed:
  `hpc.service.security.authenticationTokenSignatureKey`, `hpc.integration.ldap.username`,
  `hpc.integration.ldap.password`, `hpc.dao.oracle.username`, `hpc.dao.oracle.password` and
  `hpc.dao.oracle.encryptor.key`. Each WAR also loads the external
  `file:${catalina.base}/conf/hpc-server/hpc-server.properties`, where the real values live today.
  `hpc.integration.secrets.environmentPrefix` already exists (HPCDATAMGM-2256).
- **Spring composition**: each WAR's top XML imports `classpath*:/META-INF/spring/*-beans-configuration.xml`,
  so the order in which module XMLs load is not deterministic. Beans in one module can trigger the
  creation of beans in another through `@Autowired`. The scheduler task beans (`init-method="init"`)
  are defined after the import.
- **Oracle**: `hpcOracleDataSource` is a dbcp2 `BasicDataSource` with `url`, `username`, `password`
  and `maxTotal` from properties. The pool opens lazily, on the first `getConnection()`.
  `hpcOracleEncryptor` (`dao.oracle.impl.HpcEncryptor`) receives the key as a constructor argument and
  builds AES ciphers from `key.getBytes()`. `encrypt`/`decrypt` catch every exception, log it, and
  return `null`. It is used by 8 Oracle DAOs (UserNamedQuery, DataRegistration,
  DataManagementConfiguration, QueryConfig, Event, SystemAccount, User, DataDownload).
- **Init-time DB access**: `hpcDataManagementConfigurationDAO` (`init-method="dbConnect"`: a test
  `getConnection()` that is never closed), and the app-layer `hpcSystemAccountLocator`,
  `hpcDataManagementConfigurationLocator` and `hpcQueryConfigurationLocator` (`init-method="reload"`).
  The scheduler task beans' `init()` calls bus services that read the DB, and only logs a failure.
  `hpcMetadataDAO.init` and `hpcLastAccessDAO.init` don't touch the DB. There are no bus-layer init
  hooks. `@Scheduled` methods start only after the context refreshes, and CXF serves requests only
  after the context loads.
- **LDAP**: `HpcLdapAuthenticationProxyImpl` takes the service account `username`/`password` as
  constructor arguments 2–3 (of 10) and puts them in a JNDI `environment` `Hashtable`
  (`SECURITY_PRINCIPAL`/`SECURITY_CREDENTIALS`). The service lookups (`getUserFirstLastName`,
  `getDistinguishedName`, `getNihSac`) use it. `authenticate()` copies it and replaces the principal
  and credentials with the user's own. `Hashtable` rejects `null` values.
- **JWT**: `HpcSecurityServiceImpl` injects `@Value("${hpc.service.security.authenticationTokenSignatureKey}")`
  and passes the string to jjwt 0.12.5 `signWith(SignatureAlgorithm.HS256, String)` and
  `parser().setSigningKey(String)`. Both overloads Base64-decode the string. `addSystemAccount` calls
  `systemAccountLocator.reload()`.
- **Secrets proxy (HPCDATAMGM-2256)**: `HpcSecretsProxy.getSystemAccountCredentials(system[, discriminator])`
  returns `HpcIntegratedSystemAccount`. `HpcSecretsProxyImpl` strictly requires exactly
  `username`/`password`, and counts unexpected keys without naming them.
  `HpcIntegratedSystemAccount` (domain-types) is also exposed in the REST DTO for `registerSystemAccount`.
- **Generated model**: `hpc-domain-model` and `hpc-domain-types` classes are generated with
  `cxf-xjc-ts` (`-Xts:style:simple`), so `toString()` prints every field, including credentials.
  This already applies to `HpcIntegratedSystemAccount`.
- **Tests**: JUnit 5 + Mockito tests exist from HPCDATAMGM-2256 in `hpc-integration-impl`
  (`HpcSecretsProxyImplTest`), `hpc-dao-impl` (`HpcTrinoConnectionDAOImplTest`,
  `HpcSystemAccountDAOImplTest`) and `hpc-app-service-impl` (`HpcSystemAccountLocatorTest`).
  The Spring tests in `hpc-ws-rs-test` are skipped (`skipTests`). Its mock XML still wires
  `hpcOracleEncryptor` with a constructor argument and an out-of-date 6-argument LDAP proxy.

## D1 – A startup-only loader in the application layer

**Decision**: Add `HpcSecretsLoader`, a concrete class in `gov.nih.nci.hpc.service.impl`
(like the locators, no interface), bean `hpcSecretsLoader` with `init-method="load"`, declared
first in `hpc-app-service-beans-configuration.xml`. `load()`:

1. Reads all three secrets through `HpcSecretsProxy`: `ORACLE` {username, password, key},
   `LDAP` {username, password} and `JWT` {key}. Any error fails startup before anything is applied.
2. Applies Oracle: `HpcOracleConnectionDAO.connect(username, password, encryptionKey)` (D3).
3. Applies LDAP: `HpcLdapAuthenticationProxy.setServiceAccountCredentials(username, password)` (D6).
4. Keeps the JWT key in a private field, read by `HpcSecurityServiceImpl` through a package-private
   getter (D7).

`load()` runs only once: a second call throws `UNEXPECTED_ERROR`. There is no reload method, and
`HpcSystemAccountLocator.reload()` is not changed (FR-016).

**Rationale**: TN-006 requires a higher layer to read the secret and pass the values down, as
`HpcSystemAccountLocator` does for Trino. The locator is the wrong home, because its `reload()` also
runs on `addSystemAccount` and FR-016 forbids re-reading these secrets then. It also loads
`HPC_SYSTEM_ACCOUNT` from Oracle, so it can't be the component that makes Oracle usable. Reading all
three secrets before applying any of them means a malformed `JWT` or `LDAP` secret fails startup
without having opened the Oracle pool. A single bean gives one place that is "startup secrets",
which HPCDATAMGM-2258 can extend for `IRODS`.

**Alternatives considered**:
- *Extend `HpcSystemAccountLocator.reload()`*: violates FR-016, and creates a circular start
  (Oracle is needed to load the rows).
- *A Spring `PropertySource` / `BeanFactoryPostProcessor` that resolves `${...}` placeholders from
  the secrets store*: it would keep the XML unchanged, but the secrets-store access would run outside
  the layers and before the integration beans exist. It would be a properties fallback in disguise
  (TN-001, TN-006).
- *Each consumer reads its own secret (`HpcSecurityServiceImpl` for JWT, a DAO for Oracle)*: the DAO
  would call up or reach integration directly (TN-006), and there would be three startup paths to
  order and test.

## D2 – Startup ordering: `depends-on` plus a fail-closed guard

**Decision**:
- `depends-on="hpcSecretsLoader"` on `hpcSystemAccountLocator`,
  `hpcDataManagementConfigurationLocator` and `hpcQueryConfigurationLocator` (same XML file), and on
  the scheduler task beans `hpcScheduledTasks` and `hpcMigrationScheduledTasks` (each WAR's top XML).
- Remove `init-method="dbConnect"` from `hpcDataManagementConfigurationDAO`, and delete its unused
  private `dbConnect()`. Its check moves into `HpcOracleConnectionDAO.connect` (D3).
- Guard (fail closed): until `connect` has succeeded, `hpcOracleDataSource` refuses every connection
  with a clear `SQLException` ("Oracle credentials have not been applied"), and `HpcEncryptor` throws
  `IllegalStateException` on use. Any DB access or encryption that Spring might run earlier, through a
  path nobody saw, fails startup loudly. It never connects with missing credentials or uses a missing
  key.

**Rationale**: the module XMLs load in no fixed order, and `@Autowired` chains can create a locator
from any module. `depends-on` is the Spring mechanism that forces the loader to be fully initialized
(its init-method done) first, whatever the load order. The guard turns FR-010 ("no DB read … with a
missing … credential or key") into an enforced invariant that can be tested, instead of an ordering
assumption. The scheduler beans are already instantiated after all imported beans (registration
order). The explicit `depends-on` documents the requirement and survives refactoring. It is an
ordering declaration in the composition root, not a call, so the scheduler still calls only bus
services (Principle I).

**Alternatives considered**:
- *Rely on registration order only*: fragile with `classpath*` imports and autowiring.
- *`depends-on` on `hpcOracleJdbcTemplate`/`hpcOracleDataSource`*: the DAO XML would name an app-layer
  bean (an upward reference, contrary to TN-006).
- *`SmartLifecycle`/`@Order` phases*: they order start-up callbacks, not bean `init-method`s, and the
  locators read the DB in `init-method`.
- *No guard, relying on null credentials*: the driver would attempt a login with a null user, with a
  confusing error, and the encryptor would NPE inside its own `catch` and return `null` silently.

## D3 – `HpcOracleConnectionDAO`

**Decision**: new `gov.nih.nci.hpc.dao.HpcOracleConnectionDAO` (dao-api) with
`void connect(String username, String password, String encryptionKey) throws HpcException`.
Implementation `dao.oracle.impl.HpcOracleConnectionDAOImpl`, bean `hpcOracleConnectionDAO`:
- inject `@Qualifier("hpcOracleDataSource") HpcOracleDataSource` and `@Qualifier("hpcOracleEncryptor") HpcEncryptor`;
- `synchronized`; reject a second call (`UNEXPECTED_ERROR`: startup only, FR-016); validate that the
  arguments are non-empty (`INVALID_REQUEST_INPUT`, naming the argument only);
- set the encryptor key (D4); a key that AES rejects → `SPRING_CONFIGURATION_ERROR`
  "Invalid Oracle encryption key (AES requires 16, 24 or 32 bytes)", with no value;
- test one connection (`Connection.isValid(30)`, closed with try-with-resources) using the registered
  JDBC driver directly, outside the pool; apply the credentials to the guarded data source only
  after that test succeeds. The pool's `getConnection()` can initialize dbcp2 while holding its
  internal lock; a blocked driver
  could then prevent the pool from closing during context shutdown. The independent connection runs
  on a daemon thread and is abandoned after 30 seconds. Set `oracle.net.CONNECT_TIMEOUT` and
  `oracle.net.OUTBOUND_CONNECT_TIMEOUT` to 30 seconds on that direct driver call so an abandoned
  socket attempt also terminates; don't set a read timeout, which could cut off long queries. A
  blocked-driver test verifies the timeout, fail-closed credentials, and that pool close returns
  before the driver is released. On failure → `DATABASE_ERROR`, `HpcIntegratedSystem.ORACLE`,
  message "Failed to connect to the Oracle DB with the credentials from the secrets store", with no
  driver message or cause text that could echo the username. Credentials are revoked and the key
  cleared, so the guard stays closed.

`hpcOracleDataSource` becomes `dao.oracle.impl.HpcOracleDataSource extends BasicDataSource`. It
overrides `getConnection()` and `getConnection(String, String)` to throw until
`applyCredentials(username, password)` has been called, and keeps all other `BasicDataSource`
behaviour (url, maxTotal, `destroy-method="close"`). Because the pool hasn't opened yet at that point,
no `restart()` is needed.

**Rationale**: this mirrors `HpcTrinoConnectionDAO` (TN-006) and keeps dbcp2 and the encryptor in the
persistence layer. The key is set before the test connection, but the shared pool credentials are
applied only after the direct-driver test succeeds, so no borrower can retain a connection if
validation fails. Empty arguments are rejected before the one-time attempt is consumed; once
non-empty arguments pass validation, key or connection failure consumes it and requires restart.
The test connection replaces `dbConnect` and gives a clear startup failure for wrong credentials
(spec Edge Case), as today.

**Alternatives considered**: separate `setEncryptionKey` and `connect` methods (two calls to order,
and a half-applied state); putting the guard in a JdbcTemplate wrapper (`HpcEncryptor` and any direct
`DataSource` use would bypass it).

## D4 – `HpcEncryptor` takes its key after construction

**Decision**: `HpcEncryptor` gets a no-argument constructor for Spring (bean with no `constructor-arg`)
and a package-private `void setKey(String key) throws HpcException`, which builds the two AES ciphers
from `key.getBytes()` exactly as the constructor does today. The cipher fields become `volatile`.
`encrypt`/`decrypt` throw `IllegalStateException("Oracle encryption key has not been applied")`
**outside** their existing `try/catch` when the ciphers are not set. Otherwise they behave exactly as
today (catch, log, return `null`).

**Rationale**: the key must come from the secret at runtime (FR-002), so it can't be a constructor
argument any more. `key.getBytes()` with the same default charset gives a byte-identical AES key, so
existing data decrypts (FR-009, SC-003). The guard satisfies FR-010 for encryption. Package-private
`setKey` limits callers to `HpcOracleConnectionDAOImpl` in the same package.

**Alternatives considered**: a Spring `FactoryBean` that builds the encryptor from the secret (it
would need the secrets proxy in the DAO layer, TN-006); changing `decrypt` to throw on a bad key (out
of scope, and it would change behaviour for every DAO).

## D5 – Generic secret read with per-system field sets

**Decision**:
- New domain-model type `HpcSystemSecret` (`hpc-domain-model` `HpcUser.xsd`): `integratedSystem`
  (`HpcIntegratedSystem`), and optional `username`, `password` and `key` strings. Also a new enum
  `HpcSecretField` with values `username`, `password` and `key`, which are the JSON field names.
- New `HpcSecretsProxy` method
  `HpcSystemSecret getSecret(HpcIntegratedSystem system, List<HpcSecretField> fields) throws HpcException`.
  The caller (the code for each system) passes the fields its system uses. The secret must have
  exactly those fields, each a string that is not empty, blank or the `< Configure Me >` placeholder of the bundled properties. A missing, empty, blank or placeholder field is named; extra fields are
  counted but not named, and include standard fields the system doesn't use (e.g. `key` in `LDAP`).
- `HpcSecretsProxyImpl`: one private generic read-and-parse path (by secret name and field list)
  serves `getSecret` and both `getSystemAccountCredentials` overloads. The latter request
  {username, password} and map the result to `HpcIntegratedSystemAccount` as today (FR-007, FR-015).
  The extra-field error becomes "has N unexpected key(s); only the keys <required fields> are allowed",
  for example "only the keys username and password are allowed" for AWS and Trino, which is unchanged.
- Take the JSON key names from `HpcSecretField.value()` (`username`, `password`, `key`); the
  `USERNAME_KEY` and `PASSWORD_KEY` constants are removed, so the field enum is the single source.

**Rationale**: TN-003 says the code for each system requires its fields, and FR-007 says one generic
path reads every secret. Passing the field set from the caller keeps the proxy system-agnostic, so
HPCDATAMGM-2258 can read `IRODS` {username, password, key} without changing the proxy.
`HpcIntegratedSystemAccount` is a REST DTO type (`registerSystemAccount`), so adding `key` to it would
change the API contract. The new type lives in `hpc-domain-model`, which is used only by core code
(integration-api, app-service). The existing AWS and Trino behaviour, messages and tests stay as they
are.

**Alternatives considered**:
- *Add `key` to `HpcIntegratedSystemAccount`*: a REST contract change (Principle II), and an exposure
  risk.
- *A fixed system→fields map inside the proxy*: the proxy would need to know every consumer.
- *Return `Map<String,String>`*: untyped, and it loses the field-name contract.

**Logging rule**: the generated `toString()` of `HpcSystemSecret` and `HpcIntegratedSystemAccount`
(`-Xts`) prints values, so these objects are never logged, concatenated into messages or put in
exceptions. Tests assert that no value appears in any message.

## D6 – LDAP service account credentials passed down

**Decision**: add `void setServiceAccountCredentials(String username, String password) throws HpcException`
to `HpcLdapAuthenticationProxy` (integration-api). `HpcLdapAuthenticationProxyImpl` drops the
`username`/`password` constructor arguments (10 → 8). The new method validates both values as
non-empty (`INVALID_REQUEST_INPUT`, naming the argument only) and puts them into the `environment`
`Hashtable` (`SECURITY_PRINCIPAL`/`SECURITY_CREDENTIALS`), which is thread-safe. The service lookups
throw `HpcException` (`UNEXPECTED_ERROR`, "LDAP service account credentials have not been applied")
until it has been called. `authenticate()` is unchanged: it overrides the principal with the user's own.

The method makes no bind test at startup.

**Rationale**: the proxy is in the integration layer, so the app-layer loader calling it is a downward
call (TN-006, Principle I). Today a wrong service password makes lookups fail at use time, not at
startup. A startup bind would make app startup depend on AD availability, which is a behaviour change
the spec doesn't ask for ("LDAP-based login fails, as today"). The LDAP secret is always required,
whatever `hpc.bus.ldapAuthentication` is, because FR-003 and FR-011 don't depend on that flag, and the
service lookups are used for user details whatever the login method.

**Alternatives considered**: a startup bind test (changes behaviour, and couples startup to AD); a
setter on the Impl only (the loader depends on the interface, so the method belongs there).

## D7 – JWT signing key used verbatim

**Decision**: `HpcSecurityServiceImpl` removes the `@Value` field and `@Autowired`s
`HpcSecretsLoader`. Signing and parsing call `secretsLoader.getJwtSigningKey()`
(package-private, same package), with the same jjwt `String` overloads as today. Key handling is not
changed.

**Rationale**: the same string gives the same Base64-decoded HMAC key, so tokens issued before the
deployment validate (FR-009, SC-002). `@Autowired` ensures the loader is initialized before the
security service is used. A package-private getter keeps the key out of any public API.

**Alternatives considered**: migrating to jjwt's `Keys.hmacShaKeyFor` API (it could change the key
bytes, and it is out of scope); the loader pushing the key into the security service (a two-way
dependency).

## D8 – Wrong but well-formed Oracle encryption key

**Finding**: AES-128/192/256 accepts any key of the right length. With a wrong key, `decrypt` fails
with a padding error, which the encryptor logs ("Failed to decrypt: <exception>", with no value) and
returns `null`. The apps still start: `HpcSystemAccountDAOImpl` maps a `null` password. The features
that use encrypted values (system account passwords, encrypted query and config values) then fail.
There is no known plaintext/ciphertext pair to verify the key at startup.

**Decision**: keep the behaviour. It is prevented by copying the value exactly (Jira OI 2, quickstart
check). The spec's Edge Case is reworded from "the apps fail when they load them" to "the features
that use them fail, with decryption errors logged".

## D9 – Properties and test wiring

**Decision**: remove the 6 properties from all 3 properties files, and their placeholders from the
Spring XML:
- `hpcOracleDataSource` keeps `url`/`maxTotal`, and drops `username`/`password`;
- `hpcOracleEncryptor` has no `constructor-arg`;
- `hpcLdapAuthenticationProxy` has 8 arguments.

Add the beans `hpcOracleConnectionDAO` and `hpcSecretsLoader`. In `hpc-ws-rs-test-mock.xml`,
the encryptor bean has no argument and the LDAP proxy bean uses the 8-argument form (tests are
skipped, but the context must stay consistent with the classes). The removed keys are ignored if
they are left in a file (Spring placeholders that nothing references are never read).

**Rationale**: FR-013, FR-014, Jira AC 7.
