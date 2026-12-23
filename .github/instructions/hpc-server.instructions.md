---
applyTo: "src/hpc-server/**"
---

<!-- Generated from src/hpc-server/.github/copilot-instructions.md by .github/scripts/sync-copilot-instructions.sh. Do not edit;
     edit the source and rerun the script. Relative paths below are relative to src/hpc-server/. -->

# HPC-DME API Server – Copilot Instructions

Backend REST API for NCI's HPC Data Management Environment (HPC-DME). Multi-module Maven project (`gov.nih.nci.hpc:hpc-server`, parent `gov.nih.nci.hpc:hpc`), Java 21, Spring 6, Apache CXF 4 (JAX-RS), Jakarta EE, Oracle DB, iRODS (Jargon), and several storage/transfer back ends.

Sibling projects in the repo (`../`): `hpc-web` (web UI), `hpc-cli`, `hpc-test`, `hpc-postman`, `hpc-jmeter`. Repo-level `utils/`, `scripts/`, `doc/` live at `../../`.

Spec-Driven Development uses Spec Kit at the repo root: constitution in `../../.specify/memory/constitution.md`, feature specs in `../../specs/HPCDATAMGM-<id>/`. Follow the Spec Kit conventions in `../../.github/copilot-instructions.md`.

## Build & Test
- Full build: `mvn clean install` (from this directory). Jenkins runs the same command.
- Skip tests: `mvn clean install -DskipTests`.
- Run tests only: `mvn test -P -untestable` (disables the `untestable` profile that adds `hpc-domain-model`/`hpc-dto`; works around MDEP-98).
- Single test: `mvn -pl hpc-app-service-impl -am package -Dtest=HpcDataManagementServiceImplTest#methodName -Dsurefire.failIfNoSpecifiedTests=false`. Use `package`, not `test` or `compile`: `hpc-domain-model` unpacks the packaged `hpc-domain-types` jar, so `test` fails on a clean checkout, and without `-am` stale sibling jars in `~/.m2` cause bogus compile errors.
- Unit tests: JUnit 5 + Mockito (`@ExtendWith(MockitoExtension.class)`, `@Mock`, `@InjectMocks`) in `hpc-app-service-impl` and `hpc-bus-service-impl`. `hpc-ws-rs-test` holds Spring-context REST tests; its XML mocks use `<bean class="org.mockito.Mockito" factory-method="mock"><constructor-arg type="java.lang.Class" value="..."/></bean>` (the `type` selects the right `mock` overload), and a mocked concrete class still needs beans for its `@Autowired` fields.
- Version is set in every POM; change it with `versions-maven-plugin`, never by hand in one module only.

## Review Guardrails
Recurring PR review findings; get them right the first time (constitution Principles IV, V and VIII).
- **Secrets in errors**: never attach a driver/SDK/parser exception that may contain credential text (JDBC `SQLException`, JSON errors on a secret payload) as a cause, and never log or return its message. Report the class chain and non-secret codes; dbcp2 wraps the driver exception, so read SQL state/error code from the deepest `SQLException` in the chain. Don't echo keys or values from secret payloads (give counts). Never log objects whose `toString` prints values. Read/decrypt a secret only where it is used.
- **Validate where used**: check secret and config values at startup through the code path that consumes them (e.g. build the JWT key with the same jjwt call the token code uses). Trim values, reject blanks and the bundled `< Configure Me >` placeholder, enforce the target system's rules (e.g. AWS secret-name characters), and name the property (not the value) in the error. Distinguish "missing" from "wrong type" in messages.
- **Runtime state changes** (reload, pool/client/cache swap): validate fully before publishing; a dbcp2 pool or a borrowed JDBC connection may not have authenticated, so run a bounded `SELECT 1` on a separate connection with the new credentials. Publish one immutable snapshot (one `volatile` reference, not several fields or maps); keep the previous state and undo DB writes on any failure; do nothing when the values are unchanged; serialize writers. With a DB write, split the change into prepare (load, validate, test – inside the transaction; may fail) and apply (swap pools, publish snapshots – after the commit; can't fail, so don't `restart()` a dbcp2 pool there: it opens connections). `JdbcTransactionManager` reports a commit failure as a `DataAccessException`, not a `TransactionException`; handle both. Close what you replace (pools, drivers – reuse the driver registered with `DriverManager` instead of constructing one, SDK clients) and implement `DisposableBean` for owned clients. Keep existing behavior for records the change doesn't target (e.g. unclassified Globus accounts stay in the DEFAULT pool).
- **One context per WAR**: the API, scheduler and scheduler-migration WARs each have their own Spring context; a reload triggered through the API doesn't reach the schedulers. Say how each WAR picks a change up.
- **Properties precedence**: bundled `WEB-INF/spring/*.properties` < external `${catalina.base}/conf/hpc-server/hpc-server.properties` (wins even when the value is empty) < JVM `-D` options (incl. `JAVA_TOOL_OPTIONS`) and environment variables with the same name (or upper case with `_`). A renamed key can be masked by its bundled default.
- **Diagnostics**: each failure gets its own accurate message (don't report "unreachable" for a credential-load failure); include the system, the property or secret name and the non-secret error code.
- **Tests**: cover every failure guarantee (fail closed, previous state kept, retry after a failed first call, no-op when unchanged) and assert redaction on the whole exception chain, not only `getMessage()`.
- **Keep docs in step**: when behavior changes, update the feature's spec/plan/research/data-model/contracts/quickstart, the Javadoc and these instructions in the same commit.

## Module Layering
Requests flow top-down; never call upward or skip layers in new code.

| Layer | API module | Impl module | Package |
|---|---|---|---|
| REST (JAX-RS) | `hpc-ws-rs-api` (`Hpc*RestService` interfaces) | `hpc-ws-rs-impl` (`Hpc*RestServiceImpl`, extends `HpcRestServiceImpl`) | `gov.nih.nci.hpc.ws.rs[.impl]` |
| Business services (orchestration, DTO⇄domain) | `hpc-bus-service-api` | `hpc-bus-service-impl` (`Hpc*BusServiceImpl`) | `gov.nih.nci.hpc.bus[.impl]` |
| Application services (domain logic) | `hpc-app-service-api` | `hpc-app-service-impl` (`Hpc*ServiceImpl`) | `gov.nih.nci.hpc.service[.impl]` |
| Persistence | `hpc-dao-api` (`Hpc*DAO`) | `hpc-dao-impl` (`Hpc*DAOImpl`) | `gov.nih.nci.hpc.dao`, `.dao.oracle.impl`, `.dao.trino.impl` |
| External systems | `hpc-integration-api` (`Hpc*Proxy`) | `hpc-integration-impl` | `gov.nih.nci.hpc.integration.<system>.impl` |

Other modules:
- `hpc-common` – shared utilities, `HpcException` (`gov.nih.nci.hpc.exception`), request context.
- `hpc-domain-types`, `hpc-domain-model`, `hpc-dto` – JAXB classes **generated** from XSDs via `cxf-xjc-plugin`. Edit the `.xsd` (and `.xjb` bindings) in `src/main/resources/schema/`, not generated Java. Domain types → `hpc-domain-types`/`hpc-domain-model`; REST request/response DTOs → `hpc-dto`.
- `hpc-scheduler` – separate WAR; Spring `@Scheduled` jobs (`gov.nih.nci.hpc.scheduler.impl.HpcScheduledTasksImpl`) that call `HpcSystemBusService` for upload/download transfer processing, bulk registration, events and summary reports, deep archive, and restores.
- `hpc-scheduler-migration` – separate WAR; `@Scheduled` jobs (`gov.nih.nci.hpc.scheduler.migration.impl.HpcScheduledTasksImpl`) that call `HpcDataMigrationBusService` for data migration between archives, metadata-update migrations, and auto-tiering.
- `hpc-client` – CXF JAX-RS client proxy (`HpcProxyImpl`).

## Integrations (`hpc-integration-impl`)
All code that talks to external systems, and all vendor SDK dependencies (AWS, Google, Box, Globus, Jargon, ...), must live in `hpc-integration-impl` behind `Hpc*Proxy` interfaces in `hpc-integration-api` that use HPC types only. This keeps integrated solutions switchable. Never add SDK dependencies or imports to modules above this layer.

Each archive type implements `HpcDataTransferProxy` with a class named `HpcDataTransferProxyImpl` in its own package: `aws.s3.v1`, `aws.s3.v2` (prefer AWS SDK v2; v1 is slated for removal), `globus`, `aspera`, `googledrive`, `googlecloudstorage`, `box`. Data management is iRODS (`irods.impl.HpcDataManagementProxyImpl`). Auth: `ldap`, `oidc`, `sps`. Proxies are registered in XML maps keyed by `HpcDataTransferType`. Packages start with the integrated party, then the service (e.g. `aws.s3.v2`, `aws.secretsmanager`).

Secrets: `HpcSecretsProxy` (`aws.secretsmanager.impl.HpcSecretsProxyImpl`, AWS SDK v2) reads the secret `<hpc.integration.secrets.environmentPrefix>/<HpcIntegratedSystem>` (e.g. `DEV/TRINO`, `DEV/AWS`) in the region `hpc.integration.secrets.region` in the standard structure – a JSON object with the fields `username`, `password` and `key` (optional), as non-empty strings. `getSecret(system, fields)` returns an `HpcSystemSecret` with exactly the requested `HpcSecretField`s and rejects any other key; `getSystemAccountCredentials(system)` requires exactly `username` and `password`. Store only true secrets there; configuration stays in properties. `HpcSystemAccountLocator` reads the `TRINO` and `AWS` credentials through it at startup/reload and never writes them to properties, logs or `HPC_SYSTEM_ACCOUNT`. `HpcSecretsLoader` (app-service, `init-method="load"`) reads `ORACLE` (`username`, `password`, `key`), `LDAP` (`username`, `password`) and `JWT` (`key`) once at startup – all before applying any – and applies them: Oracle through `HpcOracleConnectionDAO`, the LDAP service account through `HpcLdapAuthenticationProxy.setServiceAccountCredentials`, the JWT signing key for `HpcSecurityServiceImpl`. They are not reloaded; a change takes effect on restart. Never log `HpcSystemSecret` (its `toString` prints the values).

## Spring Configuration
- XML bean files: `*/src/main/resources/META-INF/spring/*-beans-configuration.xml` per impl module, with `<context:annotation-config/>`; dependencies injected via `@Autowired` (often `@Qualifier`) private fields.
- Runtime properties, one file per deployable WAR: `hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties` (API server), `hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties`, and `hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`. A property read by shared code (app/bus/DAO/integration) must be added to all three. Inject with `@Value("${...}")`. Never commit real credentials.
- Startup ordering: the Oracle pool, the encryptor and the LDAP service account are unusable until `hpcSecretsLoader` has run. Any bean that reads the DB (or LDAP) in its init method must declare `depends-on="hpcSecretsLoader"` (as the configuration locators and the `hpcScheduledTasks` / `hpcMigrationScheduledTasks` beans do).

## Database
Two JDBC data sources, both accessed via Spring `JdbcTemplate`; SQL is declared as `private static final String` constants in DAO impls. Use bind parameters (`?`), never string-concatenated user input.

- **Oracle** (primary, read/write) – DAO impls in `gov.nih.nci.hpc.dao.oracle.impl`. The user name, password and the `HpcEncryptor` key come from the `<prefix>/ORACLE` secret (never from properties), applied once at startup by `HpcSecretsLoader` through `HpcOracleConnectionDAO` (`oracle.impl.HpcOracleConnectionDAOImpl`: set the key, validate a bounded direct-driver test connection outside the pool, then apply the credentials to `HpcOracleDataSource`). Until that succeeds, `HpcOracleDataSource.getConnection()` and `HpcEncryptor` fail closed. Empty arguments are rejected before the one-time attempt is consumed; after non-empty arguments pass validation, a key or connection failure requires restart. Schema DDL: `hpc-dao-impl/src/main/scripts/schema/`. Per-release changes: `hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/` – add a script there for any schema change.
- **Trino** (read-only query engine, e.g. VAST catalog) – DAO impls in `gov.nih.nci.hpc.dao.trino.impl` (currently `HpcAutoTieringDAOImpl`). Beans `hpcTrinoDataSource` (`io.trino.jdbc.TrinoDriver`) and `hpcTrinoJdbcTemplate` in `hpc-dao-impl-beans-configuration.xml`; inject with `@Qualifier("hpcTrinoJdbcTemplate")`. Configured by `hpc.dao.trino.*` properties (`available`, `host`, `port`, `url`, `maxActive`, `timezone`); the Trino user name and password come from the `<prefix>/TRINO` secret. `HpcSystemAccountLocator` applies them through `HpcTrinoConnectionDAO` (`trino.impl.HpcTrinoConnectionDAOImpl`: `testConnection` runs `SELECT 1` with the new credentials on a separate connection outside the pool; after the registration commit, `applyCredentials` keeps the pool when the credentials are unchanged, otherwise `HpcTrinoDataSource` swaps in a new lazily connecting pool and closes the old one) at startup and reload, skipped when `hpc.dao.trino.available=false` (e.g. local/dev without Trino). Timestamp comparisons must account for `hpc.dao.trino.timezone`. No DDL/migration scripts for Trino.
- When a DAO interface has both Oracle and Trino implementations (e.g. `HpcAutoTieringDAO` → `hpcOracleAutoTieringDAO` / `hpcTrinoAutoTieringDAO`), register both beans with distinct ids, inject by `@Qualifier`, and select at runtime via an `EnumMap` keyed by `HpcAutoTieringSearchSource` (`ORACLE`/`TRINO`, configured per S3 archive) – see `HpcDataMigrationServiceImpl`.

## Coding Conventions
- All classes/interfaces prefixed `Hpc`; impls suffixed `Impl`; interfaces in `*-api` modules, implementations in `*-impl`.
- File header on every Java file:
  ```java
  /**
   * HpcExample.java
   *
   * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
   *
   * <p>Distributed under the OSI-approved BSD 3-Clause License. See
   * http://ncip.github.com/HPC/LICENSE.txt for details.
   */
  ```
- Class Javadoc includes `@author <a href="mailto:...">Name</a>`. Every handwritten method,
  including private helpers, must have complete Javadoc: describe its purpose, document every
  parameter with `@param`, the return value with `@return` for non-void methods, and every declared
  exception with `@throws` (typically `@throws HpcException`). Keep documentation accurate when the
  signature or behavior changes. Do not add `@return` to void methods or invent parameters, return
  values, or exceptions. `@Override` methods that implement an interface are documented on the
  interface (`*-api` module), not repeated on the implementation.
- Class layout: preserve the established declaration order. Classes are divided by banner comments
  in this order (omit sections that don't apply); add new members to the matching section using the
  same banner format:
  ```java
  // ---------------------------------------------------------------------//
  // Constants
  // ---------------------------------------------------------------------//
  ```
  `Constants` → `Instance members` → `Constructors` → `Post Construction Initialization` →
  `Methods` → `<InterfaceName> Interface Implementation` → `Helper Methods`. Private methods go
  under `Helper Methods`, last in the class. Do not reorder unrelated declarations or reorganize
  existing classes that deviate unless asked.
- Fields: a `//` comment line above each field; object fields initialized to `= null`; Spring
  dependencies injected with `@Autowired` (plus `@Qualifier` when needed) on private fields, not
  constructor injection. Impl classes keep a private/default no-arg constructor documented as
  "Constructor for Spring Dependency Injection."
- Formatting: no formatter is enforced and files mix tab and 4-space indentation. Match the
  indentation and style of the file being edited and do not reformat code you are not changing.
- Errors: throw `HpcException(message, HpcErrorType.X)` (optionally with `HpcRequestRejectReason` / cause). Use `INVALID_REQUEST_INPUT` for invalid caller input (messages like `"Null <thing>"` / `"Invalid <thing>"`) and `UNEXPECTED_ERROR` for internal failures; use the domain-specific types (`DATA_TRANSFER_ERROR`, `DATA_MANAGEMENT_ERROR`, `SPRING_CONFIGURATION_ERROR`, ...) where they fit.
- REST impls never throw: call the bus service in a `try`, `catch (HpcException e) { return errorResponse(e); }`, then return `okResponse(dto, false)` / `createdResponse(...)` from `HpcRestServiceImpl`. Normalize path parameters with `toNormalizedPath(path)`.
- DAO impls: SQL constants named `*_SQL` grouped under a `// SQL Queries.` comment; row mappers as `RowMapper<T>` lambda fields. For database failures, including `DataAccessException` from a query on an open connection, use an operation-specific sanitized message and report only SQL state, vendor error code, and exception class names. Never copy `e.getMessage()` or attach the exception as a cause: `DataAccessException` can wrap a JDBC exception whose message or cause chain contains credentials. Code that opens connections or applies credentials (pools, connection tests, reloads) follows the same rule (see Review Guardrails).
- Logging: SLF4J – `private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());` (or `static`). Use `{}` placeholders, not string concatenation. Don't log secrets/tokens.
- Validate inputs at the start of service methods; follow existing patterns in neighboring classes before introducing new libraries. For string checks use `org.apache.commons.lang3.StringUtils`.
- Reuse and extend, don't duplicate or branch (constitution Principle IX): reuse existing helpers (`hpc-common`, `HpcRestServiceImpl`, existing DAO queries) instead of copying code. Add type-specific behavior as a new implementation selected from a Spring-registered map or `EnumMap` – like the `HpcDataTransferProxy` map keyed by `HpcDataTransferType` or the auto-tiering DAOs keyed by `HpcAutoTieringSearchSource` – never as a new `if`/`switch` on the type in existing callers.
- When adding a REST endpoint: XSD/DTO in `hpc-dto` → interface in `hpc-ws-rs-api` → impl in `hpc-ws-rs-impl` → bus service API/impl → app service/DAO as needed → Spring wiring if required.
