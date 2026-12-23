#!/usr/bin/env python3
"""Cleanup of the external properties file after the HPCDATAMGM-2257 rollout, on one Tomcat host.

Commands (run as the owner of the file; neither prints a value):
- backup: copy <catalina.base>/conf/hpc-server/hpc-server.properties into an owner-only directory
  (created with mode 0700 if missing; an existing one must be a real directory owned by this user
  with no group or other permissions) as a new file with mode 0600, whatever the source's mode, and
  verify its content and modes. Prints the backup path.
- check: parse the external file as Java properties (escapes, continuations and separators decoded,
  as the app reads it) and stop if it still sets any of the 6 keys that moved to the secrets store
  or hpc.service.systemAccount.aws.region. Prints the names of the keys found, never their values.

Exits 0 on success (PASS), 1 on failure (STOP), 2 on invalid arguments.

Example:
  utils/secrets-rollout/hpc_secrets_cleanup.py backup --catalina-base /opt/tomcat \\
      --backup-dir ~/hpc-secrets-backup
  # Remove the keys from the file, then:
  utils/secrets-rollout/hpc_secrets_cleanup.py check --catalina-base /opt/tomcat \\
      --prefix DEV --region us-east-1
"""

import argparse
import os
import stat
import sys
import time

from hpc_secrets_common import ToolError, check_owner_only, validate_secret_name, value_problem
from hpc_secrets_preflight import (EXTERNAL_PROPERTIES, MOVED_PROPERTIES, PREVIOUS_REGION_PROPERTY,
                                   load_properties)

# The keys the cleanup removes from the external file, in the order they are reported.
REMOVED_KEYS = tuple(p for p, _, _ in MOVED_PROPERTIES) + (PREVIOUS_REGION_PROPERTY,)


def protected_directory(path):
    """Create the backup directory with mode 0700, or verify that an existing one is a real
    directory owned by this user with no group or other permissions."""
    try:
        os.mkdir(path, 0o700)
    except FileExistsError:
        pass
    except OSError as e:
        raise ToolError("{} can't be created ({})".format(path, type(e).__name__))
    info = os.lstat(path)
    if not stat.S_ISDIR(info.st_mode):
        raise ToolError("{} is not a directory".format(path))
    check_owner_only(path, info, "chmod 700")


def backup(source, directory):
    """Copy source to a new 0600 file in the protected directory and verify it; return its path."""
    protected_directory(directory)
    try:
        with open(source, "rb") as f:
            content = f.read()
    except OSError as e:
        raise ToolError("{} can't be read ({})".format(source, type(e).__name__))
    target = os.path.join(directory, "{}.{}".format(os.path.basename(source),
                                                    time.strftime("%Y%m%d%H%M%S")))
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | getattr(os, "O_NOFOLLOW", 0)
    try:
        fd = os.open(target, flags, 0o600)
    except FileExistsError:
        raise ToolError("{} already exists: rerun in a second".format(target))
    except OSError as e:
        raise ToolError("{} can't be created ({})".format(target, type(e).__name__))
    try:
        # The mode passed to os.open is reduced by the umask; set it explicitly.
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, "wb") as f:
            fd = None
            f.write(content)
            f.flush()
            os.fsync(f.fileno())
    except OSError as e:
        raise ToolError("{} can't be written ({})".format(target, type(e).__name__))
    finally:
        if fd is not None:
            os.close(fd)
    info = os.lstat(target)
    if not stat.S_ISREG(info.st_mode) or stat.S_IMODE(info.st_mode) != 0o600:
        raise ToolError("{} has mode {:o}, not 600".format(target, stat.S_IMODE(info.st_mode)))
    with open(target, "rb") as f:
        if f.read() != content:
            raise ToolError("{} doesn't match {}".format(target, source))
    return target


def remaining_keys(path):
    """Return the removed keys that the properties file still sets, in REMOVED_KEYS order."""
    properties = load_properties(path)
    return [key for key in REMOVED_KEYS if key in properties]


def check_settings(path, prefix, region):
    """Return missing or mismatched required secret settings from the external properties file."""
    properties = load_properties(path)
    problems = []
    for key, expected in (("hpc.integration.secrets.environmentPrefix", prefix),
                          ("hpc.integration.secrets.region", region)):
        value = properties.get(key)
        if value is None:
            problems.append("{} is missing".format(key))
        elif value_problem(value) or value != expected:
            problems.append("{} does not match the expected setting".format(key))
    return problems


def main(argv=None):
    """Run the command; return the exit code."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command")
    # Set after creation: add_subparsers(required=...) needs Python 3.7.
    commands.required = True
    backup_parser = commands.add_parser("backup", help="owner-only backup of the external file")
    backup_parser.add_argument("--catalina-base", required=True)
    backup_parser.add_argument("--backup-dir", required=True)
    check_parser = commands.add_parser("check", help="verify that the keys were removed")
    check_parser.add_argument("--catalina-base", required=True)
    check_parser.add_argument("--prefix", required=True, help="the expected secrets prefix")
    check_parser.add_argument("--region", required=True, help="the expected secrets region")
    args = parser.parse_args(argv)
    if args.command == "check":
        try:
            validate_secret_name(args.prefix + "/ORACLE")
        except ToolError as e:
            parser.error(str(e))
    source = os.path.join(args.catalina_base, EXTERNAL_PROPERTIES)
    try:
        if args.command == "backup":
            print("PASS: backed up {} to {} (mode 600)".format(source, backup(source, args.backup_dir)))
        else:
            keys = remaining_keys(source)
            settings = check_settings(source, args.prefix, args.region)
            if keys or settings:
                details = []
                if keys:
                    details.append("still sets " + ", ".join(keys))
                if settings:
                    details.append("invalid settings: " + ", ".join(settings))
                raise ToolError("{} {}".format(source, "; ".join(details)))
            print("PASS: {} sets none of the {} removed keys and has the expected prefix and region"
                  .format(source, len(REMOVED_KEYS)))
        return 0
    except ToolError as e:
        print("STOP: {}".format(e), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
