# Contract: Properties and Spring wiring changes

Applies to all 3 files: `hpc-ws-rs-impl/.../hpc-server.properties`, `hpc-scheduler/.../hpc-scheduler.properties`,
`hpc-scheduler-migration/.../hpc-scheduler-migration.properties`.

## Properties

| Property | Change | Notes |
|----------|--------|-------|
| `hpc.integration.secrets.environmentPrefix` | **added**, required | Non-secret; e.g. `DEV`; non-blank, letters, digits and `_+=.@-` only (no `/`); surrounding whitespace is trimmed; the bundled `< Configure Me >` fails startup |
| `hpc.service.systemAccount.aws.region` | kept | Region of the secrets store |
| `hpc.service.systemAccount.aws.secretName` | **removed** | Names are computed (TN-004) |
| `hpc.service.systemAccount.aws.useSecretsManager` | **removed** | Secrets store always used (TN-001) |
| `hpc.dao.trino.username` | **removed** | From `<prefix>/TRINO` |
| `hpc.dao.trino.password` | **removed** | From `<prefix>/TRINO` |
| `hpc.dao.trino.available`, `.host`, `.port`, `.url`, `.maxActive`, `.timezone` | kept | Non-secret configuration |

Leftover removed properties in a deployed file are ignored (no failure), but must be deleted (SC-002).

## Spring beans

| File | Bean | Change |
|------|------|--------|
| `hpc-integration-beans-configuration.xml` | `hpcSecretsProxy` | new – `HpcSecretsProxyImpl(environmentPrefix, region)` |
| `hpc-dao-impl-beans-configuration.xml` | `hpcTrinoDataSource` | `username`/`password` properties removed |
| `hpc-dao-impl-beans-configuration.xml` | `hpcTrinoAutoTieringDAO` | `init-method="dbConnect"` and `depends-on` removed |
| `hpc-dao-impl-beans-configuration.xml` | `hpcTrinoConnectionDAO` | new – `HpcTrinoConnectionDAOImpl` |
| `hpc-app-service-beans-configuration.xml` | `hpcSystemAccountLocator` | unchanged (`init-method="reload"`) |
