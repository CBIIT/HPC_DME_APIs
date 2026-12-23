# Contract: Secret naming and standard format

Consumed by HPC-DME system administrators (provisioning, rotation) and reused by HPCDATAMGM-2257,
-2258, -2263, -2265. See [research.md](../research.md) D3, D4.

## Name

```text
<environmentPrefix>/<HpcIntegratedSystem>[/<discriminator>]
```

- `environmentPrefix`: value of `hpc.integration.secrets.environmentPrefix` (e.g. `DEV`, `UAT`, `PROD`).
- `HpcIntegratedSystem`: the enum value as in the XSD (`AWS`, `TRINO`, later `GLOBUS`, …), case as-is.
- `discriminator`: optional, per row, defined by HPCDATAMGM-2265; none in this story.

| Environment | Prefix | Trino secret | AWS archive secret |
|-------------|--------|--------------|--------------------|
| DEV1, DEV2 | `DEV` | `DEV/TRINO` | `DEV/AWS` |
| UAT1, UAT2 | `UAT` | `UAT/TRINO` | `UAT/AWS` |
| PROD | `PROD` | `PROD/TRINO` | `PROD/AWS` |

(Prefix values are chosen per environment by operations; the table is an example.)

## Format (`SecretString`)

```json
{"username": "<string>", "password": "<string>"}
```

- Exactly these two keys; both JSON strings that are not empty, blank or the `< Configure Me >` placeholder; used verbatim.
- AWS: `username` = access key ID, `password` = secret access key (plain).
- Trino: `username` = Trino user, `password` = Trino password.
- Only true secrets: hosts, ports, URLs, pool sizes, timezones etc. stay in properties/DB (TN-013).
- Any other key makes the secret invalid until a later story extends the format.

## Read identity (IAM, per environment)

```json
{
  "Effect": "Allow",
  "Action": "secretsmanager:GetSecretValue",
  "Resource": "arn:aws:secretsmanager:<region>:<account>:secret:<prefix>/*"
}
```

Plus `kms:Decrypt` on the key if the secrets use a customer-managed KMS key. Attached to the hosts'
role (default credentials chain); never the S3 archive account.
