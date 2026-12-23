#!/usr/bin/env python3
"""Pre-deployment check of HPCDATAMGM-2257 (Oracle, LDAP and JWT secrets) on one Tomcat host.

Checks, without printing a value:
1. The running Tomcat sets none of the checked keys as a JVM system property (command line, the
   JAVA_TOOL_OPTIONS / JDK_JAVA_OPTIONS / _JAVA_OPTIONS variables, conf/catalina.properties) or an
   environment variable (Spring's relaxed names, e.g. HPC_DAO_ORACLE_PASSWORD): those would
   override the properties files.
2. The AWS CLI run by this tool resolves the same AWS identity as the Tomcat process's AWS SDK:
   the tool runs with Tomcat's real and effective uid, the AWS CLI runs with Tomcat's exact
   environment (read from /proc/<pid>/environ, never printed), so HOME, the AWS_* variables and
   anything a credential_process uses are the same, and Tomcat sets no aws.* or user.home JVM
   system property.
3. Every app uses the secrets prefix and region given. An app on the new release reads the region
   from hpc.integration.secrets.region (it is in its bundled file); for an app on the previous
   release, hpc.service.systemAccount.aws.region and, once the external file sets it (always, with
   --require-region-key), hpc.integration.secrets.region must both hold it.
4. Exactly three distinct deployed properties files are checked (API, scheduler and
   scheduler-migration). For each value that moves to the secrets store, every app on the previous release resolves the
   same value (bundled file, then the external file, which wins even when empty), and it equals the
   existing secret, if any. Values are compared as keyed digests (HMAC-SHA256 with a rollout key
   read from an owner-only file (--rollout-key-file) or entered without echo, first 16 hex digits), which can be compared across hosts but can't be used
   to test guesses without the key. Oracle keys must be valid AES key lengths and JWT keys must be
   valid Base64 HS256 keys of at least 256 bits, as the application requires. An app on the new
   release doesn't read these properties: its secret must exist and be valid.

Prints PASS (exit 0) or STOP with the reasons (exit 1); 2 on invalid arguments (including an
invalid --prefix). Needs AWS CLI v2.

Example:
  utils/secrets-rollout/hpc_secrets_preflight.py --catalina-base /opt/tomcat --prefix DEV \\
      --region us-east-1 --api-properties <api>/WEB-INF/spring/hpc-server.properties \\
      --scheduler-properties <scheduler>/WEB-INF/spring/hpc-scheduler.properties \\
      --migration-properties <migration>/WEB-INF/spring/hpc-scheduler-migration.properties \\
      --rollout-key-file ~/hpc-rollout.key
"""

import argparse
import getpass
import hashlib
import hmac
import os
import stat
import sys

import hpc_java_properties
from hpc_secrets_common import (SYSTEM_FIELDS, AwsCli, ToolError, check_owner_only, prompt_hidden,
                                read_secret, system_value_problem, validate_secret_name, value_problem)

# The properties that move to the secrets store: (property, system, field).
MOVED_PROPERTIES = (
    ("hpc.dao.oracle.username", "ORACLE", "username"),
    ("hpc.dao.oracle.password", "ORACLE", "password"),
    ("hpc.dao.oracle.encryptor.key", "ORACLE", "key"),
    ("hpc.integration.ldap.username", "LDAP", "username"),
    ("hpc.integration.ldap.password", "LDAP", "password"),
    ("hpc.service.security.authenticationTokenSignatureKey", "JWT", "key"),
)

# The secrets prefix property, and the region property of the new and the previous release.
PREFIX_PROPERTY = "hpc.integration.secrets.environmentPrefix"
REGION_PROPERTY = "hpc.integration.secrets.region"
PREVIOUS_REGION_PROPERTY = "hpc.service.systemAccount.aws.region"

# The keys no JVM system property or environment variable may set.
CHECKED_KEYS = tuple(p for p, _, _ in MOVED_PROPERTIES) + (
    PREFIX_PROPERTY, REGION_PROPERTY, PREVIOUS_REGION_PROPERTY)

# The environment variables whose value the JVM reads as options.
JVM_OPTIONS_VARIABLES = ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")

# The minimum rollout key length.
MIN_ROLLOUT_KEY_LENGTH = 32

# The external properties file, relative to catalina.base.
EXTERNAL_PROPERTIES = os.path.join("conf", "hpc-server", "hpc-server.properties")

# The labels of values that can't be compared (anything else is a digest).
PROBLEM_LABELS = ("MISSING", "EMPTY", "BLANK", "CONFIGURE-ME", "PLACEHOLDER", "INVALID-KEY")

# The whitespace that separates the options of a JVM options variable.
_OPTION_WHITESPACE = " \t\n\r\f\v"


def normalized(name):
    """Normalize a property or environment variable name as Spring's relaxed binding matches it."""
    return name.lower().replace("_", ".").replace("-", ".")


_CHECKED = {normalized(key): key for key in CHECKED_KEYS}


def checked_key(name):
    """Return the checked key a property or variable name would set, or None."""
    return _CHECKED.get(normalized(name.strip("\"'")))


class Proc(object):
    """Reads the processes of a /proc file system (a directory in the tests)."""

    def __init__(self, root):
        self.root = root

    def read(self, pid, name):
        """Read /proc/<pid>/<name> as NUL-separated entries."""
        with open(os.path.join(self.root, str(pid), name), "rb") as f:
            data = f.read().decode("utf-8", "replace")
        return [entry for entry in data.split("\0") if entry]

    def uids(self, pid):
        """Return the (real, effective) uid of a process, from /proc/<pid>/status."""
        with open(os.path.join(self.root, str(pid), "status"), "rb") as f:
            for line in f.read().decode("utf-8", "replace").splitlines():
                if line.startswith("Uid:") and len(line.split()) >= 3:
                    return int(line.split()[1]), int(line.split()[2])
        raise ToolError("The uid of process {} can't be read".format(pid))

    def cwd(self, pid):
        """Return the process working directory from /proc/<pid>/cwd."""
        try:
            return os.readlink(os.path.join(self.root, str(pid), "cwd"))
        except OSError as e:
            raise ToolError("Tomcat process {} working directory can't be read ({})"
                            .format(pid, type(e).__name__))

    def find_tomcat(self, catalina_base):
        """Return the pid of the one process started with -Dcatalina.base=<catalina_base>."""
        wanted = _base_argument(catalina_base)
        try:
            pids = [entry for entry in os.listdir(self.root) if entry.isdigit()]
        except OSError:
            raise ToolError("{} can't be read: pass --pid".format(self.root))
        found = []
        for pid in pids:
            try:
                arguments = self.read(pid, "cmdline")
            except OSError:
                continue
            if any(_normalized_base(argument) == wanted for argument in arguments):
                found.append(pid)
        if len(found) != 1:
            raise ToolError("{} Tomcat processes with {} found: pass --pid".format(len(found), wanted))
        return found[0]


def _base_argument(catalina_base):
    """Return the -Dcatalina.base=<path> argument of a Tomcat with the given base."""
    return "-Dcatalina.base=" + os.path.normpath(catalina_base)


def _normalized_base(argument):
    """Normalize a -Dcatalina.base=<path> argument's path (other arguments are returned as is)."""
    prefix = "-Dcatalina.base="
    if argument.startswith(prefix) and len(argument) > len(prefix):
        return prefix + os.path.normpath(argument[len(prefix):])
    return argument


def find_overrides(proc, pid, catalina_base):
    """Return the sources that set a checked key, as "<source>: <key>" (names only, never values).
    Raises ToolError if the process can't be fully checked."""
    arguments, environment = _read_tomcat(proc, pid, catalina_base)
    overrides = []
    for name in environment:
        key = checked_key(name)
        if key:
            overrides.append("environment variable {}: {}".format(name, key))
    for source, name in _system_properties(arguments, environment, catalina_base):
        key = checked_key(name)
        if key:
            overrides.append("{}: {}".format(source, key))
    return overrides


def tool_uids():
    """Return the (real, effective) uid this tool runs as."""
    return os.getuid(), os.geteuid()


def check_aws_identity(proc, pid, catalina_base, uids, report):
    """Check that the AWS CLI, run by this tool with Tomcat's environment, resolves the same AWS
    credentials as Tomcat's AWS SDK (DefaultCredentialsProvider), and return that environment for
    the AWS CLI. With the same environment, HOME, the AWS_* variables and anything a
    credential_process uses (e.g. PATH) are the same; with the same real and effective uid, the
    passwd home directory both fall back to when HOME is unset, the file permissions and the
    instance profile are the same. Tomcat must set no aws.* or user.home JVM system property (the
    AWS CLI can't reproduce those). Prints and records uids and names only, never values."""
    arguments, environment = _read_tomcat(proc, pid, catalina_base)
    try:
        tomcat_uids = proc.uids(pid)
    except OSError as e:
        raise ToolError("Tomcat process {} can't be read ({})".format(pid, type(e).__name__))
    report.line("AWS identity: this tool runs as uid {}, Tomcat as uid {} (real/effective); the AWS "
                "CLI runs with Tomcat's environment".format(_uid_text(uids), _uid_text(tomcat_uids)))
    if tuple(uids) != tuple(tomcat_uids):
        report.stop("this tool runs as uid {}, not as Tomcat's uid {} (real/effective): run it as the "
                    "Tomcat user, so the AWS CLI reads the secrets with Tomcat's AWS identity".format(
                        _uid_text(uids), _uid_text(tomcat_uids)))
    for source, name in _system_properties(arguments, environment, catalina_base):
        if name.startswith("aws.") or name == "user.home":
            report.stop("{} sets {}, which can change the app's AWS identity and the AWS CLI can't "
                        "reproduce: set it through Tomcat's AWS_* variables or ~/.aws files instead".format(
                            source, name))
    return environment, proc.cwd(pid)


def _uid_text(uids):
    """Format a (real, effective) uid pair."""
    return "{}/{}".format(*uids)


def _read_tomcat(proc, pid, catalina_base):
    """Read a Tomcat process's arguments and environment (as a dict), and check it was started with
    the given catalina.base. Raises ToolError if it can't be read or has another base."""
    try:
        arguments = proc.read(pid, "cmdline")
        entries = proc.read(pid, "environ")
    except OSError as e:
        hint = ": run as the Tomcat user" if isinstance(e, PermissionError) else ""
        raise ToolError("Tomcat process {} can't be read ({}){}".format(pid, type(e).__name__, hint))
    # An explicit --pid may name another (or a reused) process: its overrides would be checked
    # against this base's files.
    if not any(_normalized_base(argument) == _base_argument(catalina_base) for argument in arguments):
        raise ToolError("Process {} was not started with {}: check --pid".format(
            pid, _base_argument(catalina_base)))
    environment = {}
    for entry in entries:
        name, _, value = entry.partition("=")
        environment[name] = value
    return arguments, environment


def _system_properties(arguments, environment, catalina_base):
    """Return the JVM system properties Tomcat sets, as (source, name) pairs (names only): the -D
    options of the command line and of the JVM options variables, and the properties of
    conf/catalina.properties. Raises ToolError if an options file or another catalina.properties is
    used, since those can't be checked."""
    properties = []
    option_sources = [("command line", arguments)]
    for name in JVM_OPTIONS_VARIABLES:
        if name in environment:
            option_sources.append((name, split_jvm_options(name, environment[name])))
    for source, options in option_sources:
        for option in options:
            if option.startswith("@") or "VMOptionsFile" in option or "catalina.config" in option:
                # The option itself is not shown: it may contain a secret value.
                raise ToolError("{} uses an options file (@file or VMOptionsFile) or another "
                                "catalina.properties (catalina.config): check it by hand".format(source))
            if option.startswith("-D"):
                # The name ends at the first "="; the value is never used.
                name = option[2:].partition("=")[0]
                if name:
                    properties.append(("{} -D{}".format(source, name), name))
    # Tomcat sets every property of conf/catalina.properties as a JVM system property.
    for base in _catalina_dirs(arguments, catalina_base):
        path = os.path.join(base, "conf", "catalina.properties")
        if os.path.exists(path):
            properties.extend((path, name) for name in load_properties(path))
    return properties


def split_jvm_options(source, text):
    """Split a JVM options variable into options as the JVM does: whitespace separates options
    except inside single or double quotes, which are removed; there are no escapes. Raises
    ToolError (without the text) on an unmatched quote, which the JVM rejects too."""
    options = []
    position = 0
    while position < len(text):
        while position < len(text) and text[position] in _OPTION_WHITESPACE:
            position += 1
        if position >= len(text):
            break
        option = []
        while position < len(text) and text[position] not in _OPTION_WHITESPACE:
            char = text[position]
            if char in "'\"":
                end = text.find(char, position + 1)
                if end < 0:
                    raise ToolError("{} has an unmatched quote: check it by hand".format(source))
                option.append(text[position + 1:end])
                position = end + 1
            else:
                option.append(char)
                position += 1
        options.append("".join(option))
    return options


def _catalina_dirs(arguments, catalina_base):
    """Return catalina.base and, if different, catalina.home (from the command line)."""
    dirs = [os.path.normpath(catalina_base)]
    for argument in arguments:
        if argument.startswith("-Dcatalina.home="):
            home = os.path.normpath(argument[len("-Dcatalina.home="):])
            if home not in dirs:
                dirs.append(home)
    return dirs


def load_properties(path):
    """Load a properties file as Spring does; a missing, unreadable or malformed file stops."""
    try:
        return hpc_java_properties.load(path)
    except OSError as e:
        raise ToolError("{} can't be read ({})".format(path, type(e).__name__))
    except hpc_java_properties.PropertiesError as e:
        raise ToolError("{} is malformed ({})".format(path, e))


class App(object):
    """A deployed app: its bundled properties file and the host's external file."""

    def __init__(self, path, bundled, external):
        self.path = path
        self.bundled = bundled
        self.external = external
        self.new_release = REGION_PROPERTY in bundled

    def get(self, key):
        """The value Spring resolves from the files: the external file wins, even when empty."""
        return self.external[key] if key in self.external else self.bundled.get(key)

    def region_properties(self, require_region_key=False):
        """The properties that must hold the secrets region: the one this release reads it from
        and, on the previous release, the new release's key once the external file sets it (or
        always, if require_region_key, i.e. after it was added for the upgrade)."""
        if self.new_release:
            return [REGION_PROPERTY]
        if require_region_key or REGION_PROPERTY in self.external:
            return [PREVIOUS_REGION_PROPERTY, REGION_PROPERTY]
        return [PREVIOUS_REGION_PROPERTY]


class Report(object):
    """Collects the output lines and the reasons to stop."""

    def __init__(self):
        self.stops = []

    def line(self, text):
        """Print a line."""
        print(text)

    def stop(self, reason):
        """Record a reason to stop."""
        self.stops.append(reason)


def read_rollout_key(path):
    """Read the rollout key from the first line of a regular file owned by this user with no group
    or other permissions (not a symbolic link). Never prints the key."""
    try:
        fd = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
    except OSError as e:
        raise ToolError("{} can't be read ({})".format(path, type(e).__name__))
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode):
            raise ToolError("{} is not a regular file".format(path))
        check_owner_only(path, info, "chmod 600")
        content = b""
        chunk = os.read(fd, 65536)
        while chunk:
            content += chunk
            chunk = os.read(fd, 65536)
    finally:
        os.close(fd)
    try:
        lines = content.decode("utf-8").splitlines()
    except UnicodeDecodeError:
        raise ToolError("{} is not UTF-8 text".format(path))
    if len(lines) != 1:
        raise ToolError("{} must hold the rollout key on one line".format(path))
    return lines[0]


def value_label(value, mac_key, system, field):
    """Return a value's digest, or why it can't be one: MISSING, EMPTY, BLANK, CONFIGURE-ME or
    PLACEHOLDER (a ${...} reference, not resolved here), or INVALID-KEY."""
    if value is None:
        return "MISSING"
    problem = value_problem(value)
    if problem:
        if problem == "is empty":
            return "EMPTY"
        if problem == "is blank":
            return "BLANK"
        return "CONFIGURE-ME"
    if "${" in value:
        return "PLACEHOLDER"
    if system_value_problem(system, field, value):
        return "INVALID-KEY"
    return digest(mac_key, value)


def digest(mac_key, value):
    """The keyed digest of a value: HMAC-SHA256, first 16 hex digits."""
    # surrogatepass: a lone surrogate (a \uD800-\uDFFF escape without its pair) can't fail it.
    return hmac.new(mac_key.encode("utf-8", "surrogatepass"), value.encode("utf-8", "surrogatepass"),
                    hashlib.sha256).hexdigest()[:16]


def check_settings(apps, prefix, region, report, require_region_key=False):
    """Check that every app uses the given secrets prefix and region (non-secret values); with
    require_region_key, apps on the previous release must also have the new release's region key."""
    for app in apps:
        checks = [(PREFIX_PROPERTY, prefix)] + [(key, region) for key in app.region_properties(require_region_key)]
        for key, expected in checks:
            value = app.get(key)
            report.line("  {} = {}  {}".format(key, "MISSING" if value is None else value, app.path))
            if key == REGION_PROPERTY and require_region_key and key not in app.external:
                report.stop("{} must be set in the external properties file: {}".format(key, app.path))
                continue
            if value != expected:
                report.stop("{} uses {} = {}, not {}".format(app.path, key, value, expected))


def load_apps(paths, external):
    """Load exactly the API, scheduler and migration properties files, rejecting duplicate files
    before comparing any configuration."""
    app_files = (("API", paths[0], "hpc-server.properties"),
                 ("scheduler", paths[1], "hpc-scheduler.properties"),
                 ("scheduler-migration", paths[2], "hpc-scheduler-migration.properties"))
    identities = set()
    apps = []
    for name, path, expected_name in app_files:
        if os.path.basename(path) != expected_name:
            raise ToolError("{} properties file must be named {}".format(name, expected_name))
        try:
            info = os.stat(path)
        except OSError as e:
            raise ToolError("{} can't be read ({})".format(path, type(e).__name__))
        identity = (info.st_dev, info.st_ino)
        if identity in identities:
            raise ToolError("Pass three distinct deployed properties files, one for each application")
        identities.add(identity)
        apps.append(App(path, load_properties(path), external))
    return apps


def check_values(apps, prefix, region, mac_key, aws, report):
    """Compare each moved value across the apps on the previous release and with the secret."""
    secrets = {}
    for prop, system, field in MOVED_PROPERTIES:
        name = "{}/{}".format(prefix, system)
        if system not in secrets:
            secrets[system] = read_secret(aws, region, name, SYSTEM_FIELDS[system])
        secret = secrets[system]
        report.line("{} -> {} {}".format(prop, name, field))
        labels = set()
        for app in apps:
            if app.new_release:
                report.line("  {:<16}  {} (new release: reads the secret)".format("n/a", app.path))
                continue
            label = value_label(app.get(prop), mac_key, system, field)
            report.line("  {:<16}  {}".format(label, app.path))
            if label in PROBLEM_LABELS:
                report.stop("{} in {}: {}".format(prop, app.path, label))
            labels.add(label)
        if secret.status == "found":
            secret_label = digest(mac_key, secret.values[field])
            report.line("  {:<16}  {} (existing secret, version {})".format(
                secret_label, name, secret.version))
            labels.add(secret_label)
        elif secret.status == "absent":
            report.line("  {:<16}  {} (no existing secret)".format("none", name))
            if any(app.new_release for app in apps):
                report.stop("{} doesn't exist, but an app is on the new release".format(name))
        else:
            report.line("  {:<16}  {} ({})".format("ERROR", name, secret.reason))
            report.stop("{}: {}".format(name, secret.reason))
        digests = labels.difference(PROBLEM_LABELS)
        if len(digests) > 1:
            report.stop("{} differs between the apps or from {}".format(prop, name))


def main(argv=None, prompt=getpass.getpass, aws=None, proc_root="/proc", uids=None):
    """Run the check and return the exit status."""
    parser = argparse.ArgumentParser(
        description="Pre-deployment check of the Oracle, LDAP and JWT values (HPCDATAMGM-2257).")
    parser.add_argument("--catalina-base", required=True, help="the Tomcat catalina.base")
    parser.add_argument("--api-properties", required=True, help="API WEB-INF/spring/hpc-server.properties")
    parser.add_argument("--scheduler-properties", required=True,
                        help="scheduler WEB-INF/spring/hpc-scheduler.properties")
    parser.add_argument("--migration-properties", required=True,
                        help="scheduler-migration WEB-INF/spring/hpc-scheduler-migration.properties")
    parser.add_argument("--prefix", required=True, help="the secrets prefix, e.g. DEV")
    parser.add_argument("--region", required=True, help="the secrets region, e.g. us-east-1")
    parser.add_argument("--pid", help="the Tomcat pid (default: found by -Dcatalina.base)")
    parser.add_argument("--rollout-key-file",
                        help="an owner-only (0600) file holding the rollout key (default: ask for it "
                             "without echo)")
    parser.add_argument("--require-region-key", action="store_true",
                        help="apps on the previous release must also set {} in the external file "
                             "(use after adding it for the upgrade)".format(REGION_PROPERTY))
    args = parser.parse_args(argv)
    try:
        validate_secret_name(args.prefix + "/ORACLE")
    except ToolError as e:
        parser.error(str(e))
    report = Report()
    try:
        proc = Proc(proc_root)
        pid = args.pid or proc.find_tomcat(args.catalina_base)
        overrides = find_overrides(proc, pid, args.catalina_base)
        report.line("Tomcat pid {}: {} override(s) of the checked keys".format(pid, len(overrides)))
        for override in overrides:
            report.line("  " + override)
            report.stop("overridden by " + override)
        tomcat_environment, tomcat_cwd = check_aws_identity(
            proc, pid, args.catalina_base, uids or tool_uids(), report)

        external = load_properties(os.path.join(args.catalina_base, EXTERNAL_PROPERTIES))
        apps = load_apps((args.api_properties, args.scheduler_properties, args.migration_properties), external)
        report.line("Secrets prefix {} and region {}:".format(args.prefix, args.region))
        check_settings(apps, args.prefix, args.region, report, args.require_region_key)
        if report.stops:
            raise ToolError("; ".join(report.stops))

        if args.rollout_key_file:
            mac_key = read_rollout_key(args.rollout_key_file)
        else:
            mac_key = prompt_hidden(prompt, "Rollout key (input hidden): ")
        if len(mac_key) < MIN_ROLLOUT_KEY_LENGTH:
            raise ToolError("The rollout key must have at least {} characters"
                            .format(MIN_ROLLOUT_KEY_LENGTH))
        check_values(apps, args.prefix, args.region, mac_key,
                     aws or AwsCli(tomcat_environment, tomcat_cwd), report)
        if report.stops:
            raise ToolError("; ".join(report.stops))
    except ToolError as e:
        print("STOP: {}".format(e), file=sys.stderr)
        return 1
    except (KeyboardInterrupt, EOFError):
        print("\nSTOP: cancelled", file=sys.stderr)
        return 1
    print("PASS: compare the digests with the other hosts that use prefix {}".format(args.prefix))
    return 0


if __name__ == "__main__":
    sys.exit(main())
