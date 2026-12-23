#!/usr/bin/env python3
"""Create an HPC-DME secret in AWS Secrets Manager, or verify an existing one.

Reads each value twice without echo (the terminal is restored even on Ctrl-C; it stops if the echo
can't be turned off), checks it as the app does, and then:
- if the secret doesn't exist, creates it from an owner-only temporary file and reads it back;
- if it exists, never changes it: read again after the values are entered, it must be valid and
  hold exactly the values entered.
The fields must be exactly those the server requires for the system (SYSTEM_FIELDS).
Prints only names, statuses and version IDs, never a value. Exits 0 when the secret holds the
values entered, 1 on any failure (stop: don't deploy), 2 on invalid arguments (including a --name
or --fields value that isn't valid for the system). Needs AWS CLI v2.

Example:
  utils/secrets-rollout/hpc_secret_provision.py --region us-east-1 --name DEV/TRINO \\
      --fields username,password
"""

import argparse
import getpass
import shlex
import sys

from hpc_secrets_common import (AwsCli, ToolError, create_secret, parse_fields, prompt_hidden,
                                create_repair_receipt, repair_secret_value, read_repair_receipt,
                                read_secret, remove_repair_receipt, system_fields,
                                system_value_problem, termination_handlers, validate_secret_name,
                                value_problem)


def read_values(system, fields, prompt):
    """Read each field's value twice without echo; the two entries must match and be valid."""
    values = {}
    for field in fields:
        value = prompt_hidden(prompt, "{} (input hidden): ".format(field))
        if prompt_hidden(prompt, "{} again: ".format(field)) != value:
            raise ToolError("The two entries for {} differ".format(field))
        problem = system_value_problem(system, field, value)
        if problem:
            raise ToolError("The value entered for {} {}".format(field, problem))
        values[field] = value
    return values


def provision(aws, region, name, fields, description, prompt):
    """Create or verify the secret. Returns the line to print on success; raises ToolError."""
    # The first read stops on access or format errors before any value is entered.
    existing = read_secret(aws, region, name, fields)
    if existing.status == "error":
        raise ToolError("{} could not be read: {}".format(name, existing.reason))
    system = name.rsplit("/", 1)[-1]
    values = read_values(system, fields, prompt)

    if existing.status == "absent":
        creation, error = create_secret(aws, region, name, description, values)
        if creation is not None and error:
            raise ToolError("{} was created, but the create response could not be verified; "
                            "no repair receipt is available ({})".format(name, error))
        if error == "ResourceExistsException":
            # Created concurrently (e.g. from another host): verify it like any existing secret.
            pass
        elif error:
            raise ToolError("{} could not be created: {}".format(name, error))
        else:
            created = read_secret(aws, region, name, fields)
            if (created.status != "found" or created.values != values
                    or created.version != creation.version or created.arn != creation.arn):
                reason = created.reason or (
                    "read-back verification found different values or version"
                    if created.status == "found" else created.status)
                try:
                    receipt_path = create_repair_receipt(
                        region, name, creation.arn, creation.version)
                except ToolError as e:
                    raise ToolError("{} was created as version {} (ARN {}) but read-back "
                                    "verification failed: {}; no repair receipt is available: {}"
                                    .format(name, creation.version, creation.arn, reason, e))
                raise ToolError("{} was created as version {} (ARN {}) but read-back verification "
                                "failed: {}; repair only with --repair-version {} "
                                "--repair-receipt {}".format(name, creation.version, creation.arn,
                                                             reason, creation.version,
                                                             shlex.quote(receipt_path)))
            return "CREATED {} (version {}): read back and verified".format(name, creation.version)

    # Read again: the secret may have changed (e.g. been rotated) while the values were entered.
    existing = read_secret(aws, region, name, fields)
    if existing.status != "found":
        raise ToolError("{} could not be read: {}".format(name, existing.reason or existing.status))
    if existing.values != values:
        raise ToolError("{} exists with other values than entered; it was not changed. Another "
                        "environment with the same prefix may use it: resolve the difference or use "
                        "another prefix".format(name))
    return "EXISTS {} (version {}): holds the values entered, not changed".format(name, existing.version)


def repair(aws, region, name, fields, version, receipt_path, prompt):
    """Repair only the secret version recorded by this tool after a failed create read-back."""
    receipt = read_repair_receipt(receipt_path)
    if (receipt["region"] != region or receipt["name"] != name
            or receipt["version"] != version):
        raise ToolError("The repair receipt does not match the requested secret, region and version")
    existing = read_secret(aws, region, name, fields)
    if existing.version != version or existing.arn != receipt["arn"]:
        raise ToolError("{} is not at the version and ARN recorded by the failed create; "
                        "refusing repair".format(name))
    system = name.rsplit("/", 1)[-1]
    values = read_values(system, fields, prompt)
    current = read_secret(aws, region, name, fields)
    if current.version != version or current.arn != receipt["arn"]:
        raise ToolError("{} changed while entering values; refusing repair".format(name))
    error, stage, cleanup_error = repair_secret_value(aws, region, name, values, current.version)
    if error:
        raise ToolError("{} could not be repaired: {}".format(name, error))
    repaired = read_secret(aws, region, name, fields)
    if repaired.status != "found" or repaired.version == version or repaired.values != values:
        raise ToolError("{} repair could not be verified (current version {}, ARN {})"
                        .format(name, repaired.version, repaired.arn))
    remove_repair_receipt(receipt_path, receipt)
    result = "REPAIRED {} (version {}): read back and verified".format(name, repaired.version)
    if cleanup_error:
        result += "; WARNING: remove temporary staging label {} from version {} ({})".format(
            stage, repaired.version, cleanup_error)
    return result


def main(argv=None, prompt=getpass.getpass, aws=None):
    """Run the tool and return the exit status."""
    parser = argparse.ArgumentParser(
        description="Create an HPC-DME secret, or verify an existing one, without echoing values.")
    parser.add_argument("--region", required=True, help="AWS region, e.g. us-east-1")
    parser.add_argument("--name", required=True, help="secret name <prefix>/<SYSTEM>, e.g. DEV/TRINO")
    parser.add_argument("--fields", required=True,
                        help="comma-separated fields, exactly those of the system: "
                             "username,password for TRINO, AWS and LDAP; "
                             "username,password,key for ORACLE; key for JWT")
    parser.add_argument("--description", help="secret description (default: DME <SYSTEM> secret)")
    parser.add_argument("--repair-version",
                        help="repair only after a failed create read-back, if the current version "
                             "matches the version ID reported by that run")
    parser.add_argument("--repair-receipt",
                        help="owner-only receipt path printed after a failed create read-back")
    args = parser.parse_args(argv)
    if bool(args.repair_version) != bool(args.repair_receipt):
        parser.error("--repair-version and --repair-receipt must be provided together")
    try:
        system = validate_secret_name(args.name)[1]
        fields = system_fields(system, parse_fields(args.fields))
    except ToolError as e:
        parser.error(str(e))
    with termination_handlers():
        try:
            description = args.description or "DME {} secret ({})".format(system, ", ".join(fields))
            if args.repair_version:
                print(repair(aws or AwsCli(), args.region, args.name, fields, args.repair_version,
                             args.repair_receipt, prompt))
            else:
                print(provision(aws or AwsCli(), args.region, args.name, fields, description, prompt))
            return 0
        except ToolError as e:
            print("STOPPED: {}".format(e), file=sys.stderr)
            return 1
        except (KeyboardInterrupt, EOFError):
            print("\nSTOPPED: cancelled", file=sys.stderr)
            return 1


if __name__ == "__main__":
    sys.exit(main())
