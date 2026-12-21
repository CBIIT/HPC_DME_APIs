# HPC-DME API Server – Copilot Instructions

Backend REST API for NCI's HPC Data Management Environment (HPC-DME). Multi-module Maven project (`gov.nih.nci.hpc:hpc-server`, parent `gov.nih.nci.hpc:hpc`), Java 21, Spring 6, Apache CXF 4 (JAX-RS), Jakarta EE, Oracle DB, iRODS (Jargon), and several storage/transfer back ends.

Sibling projects in the repo (`../`): `hpc-web` (web UI), `hpc-cli`, `hpc-test`, `hpc-postman`, `hpc-jmeter`. Repo-level `utils/`, `scripts/`, `doc/` live at `../../`.

Spec-Driven Development uses Spec Kit at the repo root: constitution in `../../.specify/memory/constitution.md`, feature specs in `../../specs/HPCDATAMGM-<id>/`. Follow the Spec Kit conventions in `../../.github/copilot-instructions.md`.

## Build & Test
- Full build: `mvn clean install` (from this directory). Jenkins runs the same command.
- Skip tests: `mvn clean install -DskipTests`.
- Run tests only: `mvn test -P -untestable` (disables the `untestable` profile that adds `hpc-domain-model`/`hpc-dto`; works around MDEP-98).
- Single test: `mvn -pl hpc-app-service-impl test -Dtest=HpcDataManagementServiceImplTest#methodName` (build dependent modules first with `install`).
- Unit tests: JUnit 5 + Mockito (`@ExtendWith(MockitoExtension.class)`, `@Mock`, `@InjectMocks`) in `hpc-app-service-impl` and `hpc-bus-service-impl`. `hpc-ws-rs-test` holds Spring-context REST tests.
- Version is set in every POM; change it with `versions-maven-plugin`, never by hand in one module only.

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

Each archive type implements `HpcDataTransferProxy` with a class named `HpcDataTransferProxyImpl` in its own package: `s3.v1`, `s3.v2` (prefer AWS SDK v2; v1 is slated for removal), `globus`, `aspera`, `googledrive`, `googlecloudstorage`, `box`. Data management is iRODS (`irods.impl.HpcDataManagementProxyImpl`). Auth: `ldap`, `oidc`, `sps`. Proxies are registered in XML maps keyed by `HpcDataTransferType`. New packages start with the integrated party, then the service (e.g. `aws.secretsmanager` for a new AWS Secrets Manager integration).

Secrets (AWS Secrets Manager): `HpcSystemAccountLocator` (app-service) reads them directly with AWS SDK v1 in `reload()` (startup and system account reload), only when `hpc.service.systemAccount.aws.useSecretsManager=true`. It uses the current `AWS` row of `HPC_SYSTEM_ACCOUNT` as the AWS credentials, reads the secret named by `hpc.service.systemAccount.aws.secretName` (keys `AccessKeyId`, `SecretAccessKey`) in `hpc.service.systemAccount.aws.region` and updates the `AWS` row when the access key changed, then (unless `hpc.dao.trino.available=false`) reads the secret `trino` (keys `hpc.dao.trino.username`, `hpc.dao.trino.password`) and applies them to the Trino pool. Never log secret values.

## Spring Configuration
- XML bean files: `*/src/main/resources/META-INF/spring/*-beans-configuration.xml` per impl module, with `<context:annotation-config/>`; dependencies injected via `@Autowired` (often `@Qualifier`) private fields.
- Runtime properties, one file per deployable WAR: `hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties` (API server), `hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties`, and `hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`. A property read by shared code (app/bus/DAO/integration) must be added to all three. Inject with `@Value("${...}")`. Never commit real credentials.

## Database
Two JDBC data sources, both accessed via Spring `JdbcTemplate`; SQL is declared as `private static final String` constants in DAO impls. Use bind parameters (`?`), never string-concatenated user input.

- **Oracle** (primary, read/write) – DAO impls in `gov.nih.nci.hpc.dao.oracle.impl`. Schema DDL: `hpc-dao-impl/src/main/scripts/schema/`. Per-release changes: `hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/` – add a script there for any schema change.
- **Trino** (read-only query engine, e.g. VAST catalog) – DAO impls in `gov.nih.nci.hpc.dao.trino.impl` (currently `HpcAutoTieringDAOImpl`). Beans `hpcTrinoDataSource` (dbcp2 `BasicDataSource`, `io.trino.jdbc.TrinoDriver`) and `hpcTrinoJdbcTemplate` in `hpc-dao-impl-beans-configuration.xml`; inject with `@Qualifier("hpcTrinoJdbcTemplate")`. Configured by `hpc.dao.trino.*` properties (`available`, `host`, `port`, `url`, `username`, `password`, `maxActive`, `timezone`); the data source starts with `hpc.dao.trino.username`/`password`. When the secrets manager is enabled, `HpcSystemAccountLocator` replaces them with the values from the `trino` secret on the injected `hpcTrinoDataSource` and restarts the pool (synchronized on the data source). `HpcAutoTieringDAOImpl.dbConnect()` tests the connection at startup, skipped when `hpc.dao.trino.available=false` (e.g. local/dev without Trino). Timestamp comparisons must account for `hpc.dao.trino.timezone`. No DDL/migration scripts for Trino.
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
- DAO impls: SQL constants named `*_SQL` grouped under a `// SQL Queries.` comment; row mappers as `RowMapper<T>` lambda fields; wrap `DataAccessException` as `new HpcException("Failed to ...: " + e.getMessage(), HpcErrorType.DATABASE_ERROR, HpcIntegratedSystem.ORACLE, e)`.
- Logging: SLF4J – `private final Logger logger = LoggerFactory.getLogger(this.getClass().getName());` (or `static`). Use `{}` placeholders, not string concatenation. Don't log secrets/tokens.
- Validate inputs at the start of service methods; follow existing patterns in neighboring classes before introducing new libraries. For string checks use `org.apache.commons.lang3.StringUtils`.
- When adding a REST endpoint: XSD/DTO in `hpc-dto` → interface in `hpc-ws-rs-api` → impl in `hpc-ws-rs-impl` → bus service API/impl → app service/DAO as needed → Spring wiring if required.
