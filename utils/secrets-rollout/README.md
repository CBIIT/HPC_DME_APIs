# HPC-DME secrets rollout tools

Operator tools for moving HPC-DME credentials and keys into AWS Secrets Manager. Secrets are named
`<prefix>/<SYSTEM>` (e.g. `DEV/TRINO`), where the prefix is the
`hpc.integration.secrets.environmentPrefix` property. Each holds a JSON object with exactly the
system's fields as non-blank strings, which is the format the server checks at startup:
`username,password` for `TRINO` and `AWS`. The tools reject other field sets. Every environment that uses the same prefix shares the secrets.

Requirements: Python 3.6+ (standard library only), and AWS CLI v2 (v1 doesn't report service errors
with their own exit status) with an identity that can read the secrets and, to create them,
`secretsmanager:CreateSecret`. Run the tools from an interactive terminal: they stop if the input
echo can't be turned off. They never print a value, put one on a command line or show AWS CLI
output (it may contain credentials, e.g. from a `credential_process` helper). An AWS CLI failure is
reported by its AWS error code only when the CLI exits with the service-error status (254), its
whole error output is that operation's error line, and the code is a known AWS error code; any
other failure is reported as an unrecognized AWS CLI error, and the tools stop. Only that
recognized `ResourceNotFoundException` counts as "not found".

## `hpc_secret_provision.py` — create or verify a secret

```bash
utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/TRINO --fields username,password
```

- It first reads the secret. If the read fails for any reason other than "not found" (for example
  access denied), it stops before asking for any value.
- It checks that `--fields` is exactly the system's field set before any AWS call.
- It asks for each value twice without echo. The two entries must match, and a value must not be
  blank or the `< Configure Me >` placeholder.
- If the secret doesn't exist, it creates it from a file in a new owner-only temporary directory,
  deletes the file, and reads the secret back to verify it: `CREATED <name> (version <id>)`.
- If the secret exists, it never changes it. Read again after the values are entered (it may have
  been rotated meanwhile), the secret must be valid and hold exactly the values entered: `EXISTS <name> (version <id>)`. Otherwise it stops, because another environment with the
  same prefix may use it.
- Exit status: 0 when the secret holds the values entered, 1 on any failure (`STOPPED: <reason>`;
  don't deploy), 2 on invalid arguments, including a `--name` or `--fields` value that isn't valid
  for the system (no AWS call is made). It is safe to rerun.

## Tests

```bash
python3 -m unittest discover -s utils/secrets-rollout/tests
```

The tests run the tools against a fake `aws` CLI (`tests/fake_aws.py`), in a workspace under
`utils/secrets-rollout/target/` (not `/tmp`, which CI agents mount `noexec`). They cover the success and
failure paths, and they check that no value appears in the output, in the AWS CLI arguments or in a
leftover file.
