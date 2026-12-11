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

Each archive type implements `HpcDataTransferProxy` with a class named `HpcDataTransferProxyImpl` in its own package: `s3.v1`, `s3.v2` (prefer AWS SDK v2; v1 is slated for removal), `globus`, `aspera`, `googledrive`, `googlecloudstorage`, `box`. Data management is iRODS (`irods.impl.HpcDataManagementProxyImpl`). Auth: `ldap`, `oidc`, `sps`. Proxies are registered in XML maps keyed by `HpcDataTransferType`.

## Spring Configuration
- XML bean files: `*/src/main/resources/META-INF/spring/*-beans-configuration.xml` per impl module, with `<context:annotation-config/>`; dependencies injected via `@Autowired` (often `@Qualifier`) private fields.
- Runtime properties, one file per deployable WAR: `hpc-ws-rs-impl/src/main/resources/WEB-INF/spring/hpc-server.properties` (API server), `hpc-scheduler/src/main/resources/WEB-INF/spring/hpc-scheduler.properties`, and `hpc-scheduler-migration/src/main/resources/WEB-INF/spring/hpc-scheduler-migration.properties`. A property read by shared code (app/bus/DAO/integration) must be added to all three. Inject with `@Value("${...}")`. Never commit real credentials.

## Database
Two JDBC data sources, both accessed via Spring `JdbcTemplate`; SQL is declared as `private static final String` constants in DAO impls. Use bind parameters (`?`), never string-concatenated user input.

- **Oracle** (primary, read/write) – DAO impls in `gov.nih.nci.hpc.dao.oracle.impl`. Schema DDL: `hpc-dao-impl/src/main/scripts/schema/`. Per-release changes: `hpc-dao-impl/src/main/scripts/migration/release-X.Y.Z/` – add a script there for any schema change.
- **Trino** (read-only query engine, e.g. VAST catalog) – DAO impls in `gov.nih.nci.hpc.dao.trino.impl` (currently `HpcAutoTieringDAOImpl`). Beans `hpcTrinoDataSource` (`io.trino.jdbc.TrinoDriver`) and `hpcTrinoJdbcTemplate` in `hpc-dao-impl-beans-configuration.xml`; inject with `@Qualifier("hpcTrinoJdbcTemplate")`. Configured by `hpc.dao.trino.*` properties (`available`, `host`, `port`, `url`, `username`, `password`, `maxActive`, `timezone`). Trino DAO beans use `init-method="dbConnect"` to test the connection at startup, skipped when `hpc.dao.trino.available=false` (e.g. local/dev without Trino). Timestamp comparisons must account for `hpc.dao.trino.timezone`. No DDL/migration scripts for Trino.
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
- Class Javadoc includes `@author <a href="mailto:...">Name</a>`; document public methods with `@param`, `@return`, `@throws HpcException`.
- Errors: throw `HpcException(message, HpcErrorType.X)` (optionally with `HpcRequestRejectReason` / cause). REST impls convert results/exceptions via `HpcRestServiceImpl` helpers (`okResponse`, `errorResponse`, etc.).
- Logging: SLF4J – `private final Logger logger = LoggerFactory.getLogger(getClass().getName());` (or `static`). Don't log secrets/tokens.
- Validate inputs at the start of service methods; follow existing patterns in neighboring classes before introducing new libraries.
- When adding a REST endpoint: XSD/DTO in `hpc-dto` → interface in `hpc-ws-rs-api` → impl in `hpc-ws-rs-impl` → bus service API/impl → app service/DAO as needed → Spring wiring if required.

