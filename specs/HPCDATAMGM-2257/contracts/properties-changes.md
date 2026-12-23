# Contract: Properties and Spring wiring changes

The property changes apply to all 3 files: `hpc-ws-rs-impl/.../hpc-server.properties`,
`hpc-scheduler/.../hpc-scheduler.properties` and `hpc-scheduler-migration/.../hpc-scheduler-migration.properties`.
The same keys must also be removed from each environment's external
`${catalina.base}/conf/hpc-server/hpc-server.properties`.

## Properties

| Property | Change | Source after this story |
|----------|--------|-------------------------|
| `hpc.dao.oracle.username` | **removed** | `<prefix>/ORACLE` `username` |
| `hpc.dao.oracle.password` | **removed** | `<prefix>/ORACLE` `password` |
| `hpc.dao.oracle.encryptor.key` | **removed** | `<prefix>/ORACLE` `key` |
| `hpc.integration.ldap.username` | **removed** | `<prefix>/LDAP` `username` |
| `hpc.integration.ldap.password` | **removed** | `<prefix>/LDAP` `password` |
| `hpc.service.security.authenticationTokenSignatureKey` | **removed** | `<prefix>/JWT` `key` |
| `hpc.dao.oracle.dbName`, `.host`, `.port`, `.url`, `.maxActive` | kept | Non-secret configuration |
| `hpc.integration.ldap.URL`, `.base`, `.*Filter`, `.userIdDomainName` | kept | Non-secret configuration |
| `hpc.integration.secrets.environmentPrefix` | kept (HPCDATAMGM-2256) | Secrets store prefix |
| `hpc.service.systemAccount.aws.region` | **replaced** by `hpc.integration.secrets.region` (same value) | Secrets store region, read only by the integration layer (`hpcSecretsProxy`) |

The 3 WARs' bundled files no longer contain the 6 removed properties, and nothing reads them; one
left in a deployed file is ignored. The secrets store region property is renamed to match the
`hpc.integration.*` naming of the layer that reads it; the old name is no longer read. The 3 WARs
bundle `hpc.integration.secrets.region=us-east-1`, and the external
`conf/hpc-server/hpc-server.properties` overrides it, so an external file that has only the old name
does **not** fail startup: the apps silently use the bundled `us-east-1`.

Rollout of each host's external file ([quickstart.md § 4](../quickstart.md)):
1. Before deploying, add `hpc.integration.secrets.region` with the same value as
   `hpc.service.systemAccount.aws.region`; `hpc_secrets_preflight.py` checks that both hold the
   region. Keep the 6 properties and the old key: the previous release still reads them, so a
   host that isn't upgraded yet, or is rolled back, keeps working.
2. After all 3 apps on every host that uses the file run this release and a rollback is no longer
   planned, remove the 6 properties and `hpc.service.systemAccount.aws.region` (FR-014, SC-001),
   keeping an owner-only backup until the rollback window has passed.

## Spring beans

| File | Bean | Change |
|------|------|--------|
| `hpc-dao-impl-beans-configuration.xml` | `hpcOracleDataSource` | Class becomes `gov.nih.nci.hpc.dao.oracle.impl.HpcOracleDataSource`; the `username`/`password` properties are removed; `driverClassName`, `url`, `maxTotal` and `destroy-method="close"` are kept. `connectionProperties` sets `oracle.net.CONNECT_TIMEOUT=30000` and `oracle.net.OUTBOUND_CONNECT_TIMEOUT=30000` for pooled connections. |
| `hpc-dao-impl-beans-configuration.xml` | `hpcOracleEncryptor` | `constructor-arg` removed |
| `hpc-dao-impl-beans-configuration.xml` | `hpcOracleConnectionDAO` | new: `HpcOracleConnectionDAOImpl` |
| `hpc-dao-impl-beans-configuration.xml` | `hpcDataManagementConfigurationDAO` | `init-method="dbConnect"` removed |
| `hpc-integration-beans-configuration.xml` | `hpcSecretsProxy` | Region argument `${hpc.service.systemAccount.aws.region}` → `${hpc.integration.secrets.region}` |
| `hpc-integration-beans-configuration.xml` | `hpcLdapAuthenticationProxy` | `${hpc.integration.ldap.username}`/`${...password}` arguments removed (10 → 8) |
| `hpc-app-service-beans-configuration.xml` | `hpcSecretsLoader` | new, declared first: `HpcSecretsLoader`, `init-method="load"` |
| `hpc-app-service-beans-configuration.xml` | `hpcSystemAccountLocator`, `hpcDataManagementConfigurationLocator`, `hpcQueryConfigurationLocator` | + `depends-on="hpcSecretsLoader"` |
| `hpc-scheduler-beans-configuration.xml` | `hpcScheduledTasks` | + `depends-on="hpcSecretsLoader"` (ordering only) |
| `hpc-scheduler-migration-beans-configuration.xml` | `hpcMigrationScheduledTasks` | + `depends-on="hpcSecretsLoader"` (ordering only) |
| `hpc-ws-rs-test-mock.xml` (test) | `hpcOracleEncryptor`, `hpcLdapAuthenticationProxy` | No encryptor argument; 8-argument LDAP proxy |
| `hpc-ws-rs-test-mock.xml` (test) | `hpcOracleConnectionDAO`, `hpcSecretsLoader` | new Mockito mocks: `HpcSecretsLoader` (used by `hpcSecurityService`) and `HpcOracleConnectionDAO` (Spring still injects the mocked class's `@Autowired` fields), so the REST test context starts without a secrets store or Oracle DB |
