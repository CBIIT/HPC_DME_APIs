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
import sys

from hpc_secrets_common import (AwsCli, ToolError, create_secret, parse_fields, prompt_hidden,
                                read_secret, system_fields, termination_handlers, validate_secret_name,
                                value_problem)


def read_values(fields, prompt):
    """Read each field's value twice without echo; the two entries must match and be valid."""
    values = {}
    for field in fields:
        value = prompt_hidden(prompt, "{} (input hidden): ".format(field))
        if prompt_hidden(prompt, "{} again: ".format(field)) != value:
            raise ToolError("The two entries for {} differ".format(field))
        problem = value_problem(value)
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
    values = read_values(fields, prompt)

    if existing.status == "absent":
        error = create_secret(aws, region, name, description, values)
        if error == "ResourceExistsException":
            # Created concurrently (e.g. from another host): verify it like any existing secret.
            pass
        elif error:
            raise ToolError("{} could not be created: {}".format(name, error))
        else:
            created = read_secret(aws, region, name, fields)
            if created.status != "found":
                raise ToolError("{} was created but could not be read back: {}"
                                .format(name, created.reason or created.status))
            if created.values != values:
                raise ToolError("{} was created but holds other values than entered".format(name))
            return "CREATED {} (version {}): read back and verified".format(name, created.version)

    # Read again: the secret may have changed (e.g. been rotated) while the values were entered.
    existing = read_secret(aws, region, name, fields)
    if existing.status != "found":
        raise ToolError("{} could not be read: {}".format(name, existing.reason or existing.status))
    if existing.values != values:
        raise ToolError("{} exists with other values than entered; it was not changed. Another "
                        "environment with the same prefix may use it: resolve the difference or use "
                        "another prefix".format(name))
    return "EXISTS {} (version {}): holds the values entered, not changed".format(name, existing.version)


def main(argv=None, prompt=getpass.getpass, aws=None):
    """Run the tool and return the exit status."""
    parser = argparse.ArgumentParser(
        description="Create an HPC-DME secret, or verify an existing one, without echoing values.")
    parser.add_argument("--region", required=True, help="AWS region, e.g. us-east-1")
    parser.add_argument("--name", required=True, help="secret name <prefix>/<SYSTEM>, e.g. DEV/TRINO")
    parser.add_argument("--fields", required=True,
                        help="comma-separated fields, exactly those of the system: "
                             "username,password for TRINO and AWS")
    parser.add_argument("--description", help="secret description (default: DME <SYSTEM> secret)")
    args = parser.parse_args(argv)
    try:
        system = validate_secret_name(args.name)[1]
        fields = system_fields(system, parse_fields(args.fields))
    except ToolError as e:
        parser.error(str(e))
    with termination_handlers():
        try:
            description = args.description or "DME {} secret ({})".format(system, ", ".join(fields))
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
