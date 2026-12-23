# Contract: `ORACLE`, `LDAP` and `JWT` secrets (format extension)

This contract is for HPC-DME system administrators (provisioning). It extends the HPCDATAMGM-2256
contract `specs/HPCDATAMGM-2256/contracts/secret-format-and-naming.md`: the naming, the read identity
and the IAM policy are unchanged. See [research.md](../research.md) D5 and
[data-model.md](../data-model.md).

## Names

| Environment | Prefix | Oracle | LDAP | JWT |
|-------------|--------|--------|------|-----|
| DEV1, DEV2, local | `DEV` | `DEV/ORACLE` | `DEV/LDAP` | `DEV/JWT` |
| UAT1, UAT2 | `UAT` | `UAT/ORACLE` | `UAT/LDAP` | `UAT/JWT` |
| PROD | `PROD` | `PROD/ORACLE` | `PROD/LDAP` | `PROD/JWT` |

The prefix values are chosen per environment by operations, so the table is only an example. All
environments that share a prefix share these secrets, and must therefore use the same Oracle and LDAP
accounts and the same keys. The existing `<prefix>/*` IAM policy already covers the new names.

## Format (`SecretString`)

```json
{"username": "<string>", "password": "<string>", "key": "<string>"}   // <prefix>/ORACLE
{"username": "<string>", "password": "<string>"}                      // <prefix>/LDAP
{"key": "<string>"}                                                   // <prefix>/JWT
```

- Each secret has exactly the fields shown, each a JSON string that is not empty, blank or the `< Configure Me >` placeholder of the bundled properties, and the values are used
  verbatim. Any other field, including a standard field the system doesn't use, makes the secret
  invalid.
- `key` is the new optional standard field for single-value keys (TN-003). The `TRINO` and `AWS`
  secrets keep exactly `username`/`password`, and a `key` there is invalid.

## Provisioning: copy, never generate (Jira OI 1, OI 2)

| Secret field | Copied from (current properties, all 3 apps must agree) |
|---|---|
| `ORACLE.username` | `hpc.dao.oracle.username` |
| `ORACLE.password` | `hpc.dao.oracle.password` |
| `ORACLE.key` | `hpc.dao.oracle.encryptor.key` |
| `LDAP.username` | `hpc.integration.ldap.username` |
| `LDAP.password` | `hpc.integration.ldap.password` |
| `JWT.key` | `hpc.service.security.authenticationTokenSignatureKey` |

- Before copying, check that `authenticationTokenSignatureKey` and `encryptor.key` are set for each of
  the 3 apps and that each key has one value across them, using the value each app actually resolves
  (the host's external `conf/hpc-server/hpc-server.properties` overrides the WAR's bundled file).
  Compare the two keys separately. If a key is missing or the values differ, stop and resolve it first
  ([quickstart.md § 2](../quickstart.md): `utils/secrets-rollout/hpc_secrets_preflight.py` compares
  keyed digests of all 6 values, never the values).
- The secrets are shared by every environment with the same prefix (e.g. DEV1, DEV2 and local use
  `DEV`). Compare the effective values of all those environments too, and, if the prefix's secrets
  already exist, compare them with the existing secret values. If any differ, stop: resolve the
  difference, or give the environment its own prefix, before provisioning or deploying.
- `JWT.key` must be a Base64-encoded HS256 key of at least 256 bits (the jjwt requirement, unchanged).
  `HpcSecretsLoader` checks it at startup by signing and parsing a test token.
- A new JWT key rejects every existing token. A new Oracle key leaves every encrypted DB value
  unreadable.
- Copy the values with the exact bytes: no trimming, no re-encoding, and no trailing newline added by
  the tool used. The Oracle key must stay 16, 24 or 32 bytes.
