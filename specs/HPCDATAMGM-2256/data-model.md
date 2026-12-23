# Data Model: Trino and AWS archive credentials served only from the secrets store

**Feature**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

No Oracle schema change (TN-012). The entities below are external (secrets store), configuration, a
domain enum value, and in-memory state.

## System Account Secret (AWS Secrets Manager)

| Attribute | Rule |
|-----------|------|
| Name | `<environmentPrefix>/<HpcIntegratedSystem value>[/<discriminator>]`, computed by `HpcSecretsProxyImpl`; never configured or stored (TN-004, TN-005) |
| Value | `SecretString` holding a JSON object with **exactly** the keys `username` and `password` (TN-007, TN-013) |
| `username` | JSON string, not empty, blank or `< Configure Me >`, used verbatim. AWS: access key ID. Trino: Trino user |
| `password` | JSON string, not empty, blank or `< Configure Me >`, used verbatim. AWS: secret access key (plain, not HPC-encrypted). Trino: Trino password |

Validation (any failure → `HpcException`, `SPRING_CONFIGURATION_ERROR`, message names system, secret
and key, never values): secret exists and is readable; `SecretString` present; valid JSON; JSON object;
key set equals `{username, password}` (extra keys are counted, not named); each value is a string that is not empty, blank or the `< Configure Me >` placeholder (a value copied from an unset property; it is also a valid 16-byte AES key). The
old formats (`AccessKeyId`/`SecretAccessKey`, `hpc.dao.trino.username`/`hpc.dao.trino.password`) fail
as missing/extra keys.

Instances in this story: `<prefix>/AWS` (read only if an `AWS` row exists) and `<prefix>/TRINO` (read
only if `hpc.dao.trino.available=true`).

## Environment Prefix

| Attribute | Rule |
|-----------|------|
| Source | Property `hpc.integration.secrets.environmentPrefix` in all 3 properties files (non-secret) |
| Values | e.g. `DEV` (DEV1 + DEV2), `UAT` (UAT1 + UAT2), `PROD` |
| Validation | Non-blank, letters, digits and `_+=.@-` only (no `/`); otherwise bean creation fails (`SPRING_CONFIGURATION_ERROR`) |
| Relationship | Same prefix → same secrets (FR-007); IAM read identity scoped to `<prefix>/*` |

## `HpcIntegratedSystem` (hpc-domain-types, `HpcUserTypes.xsd`)

Adds enumeration value `TRINO`. Used only to compute Trino's secret name. No `HPC_SYSTEM_ACCOUNT` row
is created for it; if one exists it is loaded but never used for the Trino connection.

## `HpcIntegratedSystemAccount` (existing domain type)

Returned by `HpcSecretsProxy` with `username`, `password`, `integratedSystem` set and no properties.

## System Account row `AWS` (`HPC_SYSTEM_ACCOUNT`, unchanged)

| Column | Use after this story |
|--------|----------------------|
| `SYSTEM` = `AWS` | Presence = AWS archive account configured (TN-003) |
| `DATA_TRANSFER_TYPE`, `CLASSIFIER` | Still taken from the row |
| `USERNAME`, `PASSWORD` | Initial inserts store the submitted values (`PASSWORD` encrypted) for compatibility. This release does not read them from an AWS row or overwrite them on a metadata update. The stored AWS key must stay usable by the previous release while rollback is possible. For non-AWS rows, `PASSWORD` is decrypted only if non-null/non-empty |

## In-memory AWS overlay (`HpcSystemAccountLocator`)

For every account loaded in a reload with `integratedSystem == AWS` (in the singular system map and,
if present, the data transfer maps), `username`/`password` are replaced by the `AWS` secret's values.
The DB is never written.

## Reload states (`HpcSystemAccountLocator.reload`)

```text
[Published maps M0] --reload--> Building (new maps from DB)
   Building --AWS row present--> Reading AWS secret --ok--> overlay
   Building --no AWS row------------------------------------> (skip)
   --trino available--> Reading TRINO secret --ok--> Trino test query --ok-->
   --trino disabled------------------------------------------------------>
   Preparing configurations (dataMgmtConfigLocator.prepare) --ok-->
   Swap (can't fail): replace Trino pool if credentials changed -> publish new SystemAccounts snapshot
        -> publish one immutable Configurations snapshot -> [Published M1]
Any failure before Swap --> HpcException; M0, the configurations and the Trino pool stay in use
(startup: context fails)
```

On registration (`writeAndReload`), the account write and the steps before Swap run in one Oracle
transaction; Swap happens only after the commit. Any failure before Swap (including the commit)
rolls the write back and keeps M0, the configurations and the Trino pool.

`SystemAccounts` and the configuration locator's `Configurations` each group related maps into one
volatile snapshot. Configuration map views (`get`, `values`, `keySet`, `size`, `entrySet`) all read
the same immutable published snapshot. `HpcSystemAccountLocator.reload()` and `writeAndReload()` and
an independent configuration-only reload serialize preparation/commit/publication with the shared
`RELOAD_LOCK`. Accounts and configurations are published together under the separate, short-held
`PUBLICATION_LOCK`; transfer readers capture both snapshots under it, then do pool selection and
Globus usage queries after releasing it. This prevents stale publication and mixed-generation
account/configuration reads without blocking readers during reload preparation or Oracle queries.
