"""Shared helpers of the HPC-DME secrets rollout tools.

Secrets are named <prefix>/<SYSTEM> (e.g. DEV/TRINO) and hold a JSON object with exactly the
system's fields (SYSTEM_FIELDS) as non-blank strings, the format HpcSecretsProxyImpl and its
callers enforce at startup; other field sets are rejected. The AWS CLI gets secret values in a file,
never on its command line, values are read only with the echo off, and no error message contains a
secret value or AWS CLI output: an AWS CLI failure is reported only by a recognized AWS error code
(AWS_ERROR_CODES) or a fixed text.

Python 3.6+ standard library only; AWS CLI v2 (it exits 254 on an AWS service error).
"""

import getpass
import base64
import binascii
import json
import os
import re
import signal
import shutil
import stat
import subprocess
import tempfile
import uuid
import warnings
from contextlib import contextmanager

# The placeholder of unset values in the bundled hpc-server properties files.
CONFIGURE_ME_PLACEHOLDER = "< Configure Me >"

# The fields a secret may hold.
SECRET_FIELDS = ("username", "password", "key")

# The exact fields the server requires in each system's secret (HpcSecretsProxy callers). Other
# field sets are rejected: the server would refuse such a secret at startup.
SYSTEM_FIELDS = {
    "TRINO": ("username", "password"),
    "AWS": ("username", "password"),
    "ORACLE": ("username", "password", "key"),
    "LDAP": ("username", "password"),
    "JWT": ("key",),
}

# The characters allowed in a secret name part (as HpcSecretsProxyImpl).
_NAME_PART = re.compile(r"[A-Za-z0-9_+=.@-]+\Z")

# The AWS CLI v2 exit status of a request the service answered with an error.
AWS_SERVICE_ERROR_STATUS = 254

# The AWS error codes reported by name. Any other code may be text from elsewhere (e.g. a
# credential_process helper) and is reported as UNRECOGNIZED_AWS_ERROR.
AWS_ERROR_CODES = frozenset([
    "AccessDeniedException", "DecryptionFailure", "EncryptionFailure", "ExpiredTokenException",
    "InternalServiceError", "InvalidClientTokenId", "InvalidParameterException",
    "InvalidRequestException", "InvalidSignatureException", "KMSAccessDeniedException",
    "LimitExceededException", "PreconditionNotMetException", "RequestExpired",
    "ResourceExistsException", "ResourceNotFoundException", "ThrottlingException",
    "UnrecognizedClientException",
])

# Reported for any other AWS CLI failure. Its output is not shown: a credential_process helper's
# error output, for example, may contain credentials.
UNRECOGNIZED_AWS_ERROR = "AWS CLI error that is not a recognized AWS service error (its output is not shown)"


class ToolError(Exception):
    """A failure reported to the operator. The message never contains a secret value."""


@contextmanager
def termination_handlers():
    """Turn termination signals into exceptions so callers' cleanup blocks can run."""
    previous = {}

    def cancel(signum, _frame):
        raise ToolError("cancelled (signal {})".format(signum))

    try:
        for name in ("SIGHUP", "SIGTERM"):
            if hasattr(signal, name):
                signum = getattr(signal, name)
                previous[signum] = signal.signal(signum, cancel)
        yield
    finally:
        for signum, handler in previous.items():
            signal.signal(signum, handler)


class SecretRead(object):
    """The result of reading a secret: status "found" (values, version), "absent" or "error"
    (reason)."""

    def __init__(self, status, values=None, version=None, arn=None, reason=None):
        self.status = status
        self.values = values
        self.version = version
        self.arn = arn
        self.reason = reason


class SecretCreation(object):
    """The ARN and version returned by a successful CreateSecret operation."""

    def __init__(self, arn, version):
        self.arn = arn
        self.version = version


class AwsCli(object):
    """Runs AWS CLI commands (the "aws" executable on this tool's PATH), with this tool's
    environment or, if given, another one (e.g. Tomcat's, so the CLI resolves Tomcat's AWS
    identity). Optional environment and working directory are passed to the CLI only, never
    printed or included in its arguments."""

    def __init__(self, environment=None, cwd=None):
        self.environment = environment
        self.cwd = cwd

    def run(self, args):
        """Run "aws <args>" and return (exit status, stdout, stderr)."""
        try:
            completed = subprocess.run([shutil.which("aws") or "aws"] + list(args),
                                       stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                       universal_newlines=True, env=self.environment, cwd=self.cwd)
        except OSError as e:
            raise ToolError("The AWS CLI could not be run ({})".format(type(e).__name__))
        return completed.returncode, completed.stdout, completed.stderr


def validate_secret_name(name):
    """Check a secret name is <prefix>/<SYSTEM> with the characters the app allows, and return
    its parts."""
    parts = name.split("/")
    if len(parts) != 2 or not all(_NAME_PART.match(part) for part in parts):
        raise ToolError("Invalid secret name '{}': expected <prefix>/<SYSTEM> with letters, digits "
                        "and _+=.@- only".format(name))
    return parts


def parse_fields(text):
    """Parse a comma-separated field list (e.g. "username,password")."""
    fields = [field.strip() for field in text.split(",") if field.strip()]
    if not fields or len(set(fields)) != len(fields) or not set(fields) <= set(SECRET_FIELDS):
        raise ToolError("Invalid fields '{}': a comma-separated list of {}, each at most once"
                        .format(text, ", ".join(SECRET_FIELDS)))
    return fields


def system_fields(system, fields):
    """Check the fields are exactly those the server requires for the system's secret, and return
    them in the standard order."""
    required = SYSTEM_FIELDS.get(system)
    if required is None:
        raise ToolError("Unknown system '{}': expected one of {}".format(
            system, ", ".join(sorted(SYSTEM_FIELDS))))
    if set(fields) != set(required):
        raise ToolError("The {} secret must have exactly the fields {}".format(system, ",".join(required)))
    return list(required)


def prompt_hidden(prompt, text):
    """Read a value with the prompt function (getpass.getpass) and stop, before any value is read,
    if it can't turn the echo off (getpass then warns and falls back to echoed input)."""
    with warnings.catch_warnings():
        warnings.simplefilter("error", getpass.GetPassWarning)
        try:
            return prompt(text)
        except getpass.GetPassWarning:
            raise ToolError("Input can't be hidden here: run the tool in an interactive terminal")


def check_owner_only(path, info, mode_hint):
    """Stop unless the stat result of path belongs to this user and grants no group or other
    permissions; mode_hint is the chmod command to suggest."""
    if info.st_uid != os.geteuid():
        raise ToolError("{} is owned by uid {}, not by this user (uid {})".format(
            path, info.st_uid, os.geteuid()))
    if info.st_mode & 0o077:
        raise ToolError("{} has mode {:o}: allow access to its owner only ({})".format(
            path, stat.S_IMODE(info.st_mode), mode_hint))


def value_problem(value):
    """Return why a value can't be a secret value (as the app checks it), or None if it can."""
    if not isinstance(value, str):
        return "is not a string"
    if value == "":
        return "is empty"
    if not value.strip():
        return "is blank"
    if value.strip() == CONFIGURE_ME_PLACEHOLDER:
        return "is the placeholder " + CONFIGURE_ME_PLACEHOLDER
    return None


def system_value_problem(system, field, value):
    """Return a safe reason when a system's consumer would reject the given secret value."""
    problem = value_problem(value)
    if problem:
        return problem
    if system == "ORACLE" and field == "key":
        if len(value.encode("utf-8", "replace")) not in (16, 24, 32):
            return "is not a valid AES key length (16, 24 or 32 bytes)"
    elif system == "JWT" and field == "key":
        try:
            decoded = base64.b64decode(value + "=" * (-len(value) % 4), validate=True)
        except (binascii.Error, ValueError):
            return "is not a valid Base64 JWT key"
        if len(decoded) < 32:
            return "is shorter than the minimum 256-bit HS256 key"
    return None


def parse_secret(text, fields, system=None):
    """Parse and validate a secret string as the app does: a JSON object with exactly the given
    fields, no duplicate keys, and valid values. Returns the values by field. An error names a
    field but never a value or an unexpected key (which may itself be a secret)."""
    def no_duplicates(pairs):
        keys = [key for key, _ in pairs]
        if len(set(keys)) != len(keys):
            raise ToolError("has a duplicate key")
        return dict(pairs)

    try:
        secret = json.loads(text, object_pairs_hook=no_duplicates)
    except ValueError:
        raise ToolError("is not valid JSON")
    if not isinstance(secret, dict):
        raise ToolError("is not a JSON object")
    for field in fields:
        if field not in secret:
            raise ToolError("is missing key: " + field)
    if set(secret) - set(fields):
        raise ToolError("has an unexpected key (only {} allowed)".format(", ".join(fields)))
    for field in fields:
        problem = system_value_problem(system, field, secret[field]) if system else value_problem(secret[field])
        if problem:
            raise ToolError("has a value that {} for key: {}".format(problem, field))
    return secret


def aws_error(status, stderr, operation):
    """Describe an AWS CLI failure by a recognized AWS error code, never by its output. The code is
    used only when the CLI exited with the service-error status and its whole error output is the
    one error line of the requested operation; otherwise the failure is UNRECOGNIZED_AWS_ERROR."""
    if status != AWS_SERVICE_ERROR_STATUS:
        return UNRECOGNIZED_AWS_ERROR
    match = re.match(r"An error occurred \(([A-Za-z]+)\) when calling the {} operation"
                     r"(?: \(reached max retries: \d+\))?: [^\r\n]*\Z".format(operation),
                     (stderr or "").strip())
    if match and match.group(1) in AWS_ERROR_CODES:
        return match.group(1)
    return UNRECOGNIZED_AWS_ERROR


def read_secret(aws, region, name, fields):
    """Read and validate a secret with GetSecretValue (the only permission the app hosts have)."""
    status, stdout, stderr = aws.run(["secretsmanager", "get-secret-value", "--region", region,
                                      "--secret-id", name, "--output", "json"])
    if status != 0:
        error = aws_error(status, stderr, "GetSecretValue")
        if error == "ResourceNotFoundException":
            return SecretRead("absent")
        return SecretRead("error", reason=error)
    version = None
    arn = None
    try:
        response = json.loads(stdout)
        text = response.get("SecretString")
        version = response.get("VersionId")
        arn = response.get("ARN")
        if text is None:
            raise ToolError("is a binary secret (a JSON string is required)")
        system = name.rsplit("/", 1)[-1]
        values = parse_secret(text, fields, system)
    except (ValueError, AttributeError):
        return SecretRead("error", version=version, arn=arn, reason="unexpected AWS CLI output")
    except ToolError as e:
        return SecretRead("error", version=version, arn=arn, reason="invalid secret: it " + str(e))
    return SecretRead("found", values=values, version=version, arn=arn)


def create_secret(aws, region, name, description, values):
    """Create a secret from values written to an owner-only file in a new owner-only directory,
    which is removed afterwards. Returns (creation, error), or (None, error) if creation failed.
    Raises ToolError if the file can't be written or removed."""
    status, stdout, stderr = _write_secret(
        aws, ["secretsmanager", "create-secret", "--region", region, "--name", name,
              "--description", description, "--output", "json"], values)
    if status != 0:
        return None, aws_error(status, stderr, "CreateSecret")
    try:
        response = json.loads(stdout)
        arn = response.get("ARN")
        version = response.get("VersionId")
        if not isinstance(arn, str) or not arn or not isinstance(version, str) or not version:
            raise ValueError()
    except (ValueError, AttributeError):
        return SecretCreation(None, None), "unexpected AWS CLI output"
    return SecretCreation(arn, version), None


def repair_secret_value(aws, region, name, values, expected_current_version):
    """Create a uniquely staged version and promote it only from the expected current version."""
    stage = "HPCREPAIR-" + uuid.uuid4().hex
    status, stdout, stderr = _write_secret(
        aws, ["secretsmanager", "put-secret-value", "--region", region, "--secret-id", name,
              "--version-stages", stage, "--output", "json"], values)
    if status != 0:
        return aws_error(status, stderr, "PutSecretValue"), None, None
    try:
        version = json.loads(stdout).get("VersionId")
        if not isinstance(version, str) or not version:
            raise ValueError()
    except (ValueError, AttributeError):
        return "unexpected AWS CLI output", None, None

    command = ["secretsmanager", "update-secret-version-stage", "--region", region,
               "--secret-id", name]
    status, _, stderr = aws.run(command + ["--version-stage", "AWSCURRENT",
                                           "--move-to-version-id", version,
                                           "--remove-from-version-id", expected_current_version])
    if status == 0:
        cleanup_status, _, cleanup_stderr = aws.run(
            command + ["--version-stage", stage, "--remove-from-version-id", version])
        cleanup_error = (None if cleanup_status == 0 else
                         aws_error(cleanup_status, cleanup_stderr, "UpdateSecretVersionStage"))
        return None, stage, cleanup_error

    error = aws_error(status, stderr, "UpdateSecretVersionStage")
    cleanup_status, _, cleanup_stderr = aws.run(
        command + ["--version-stage", stage, "--remove-from-version-id", version])
    if cleanup_status != 0:
        cleanup_error = aws_error(cleanup_status, cleanup_stderr, "UpdateSecretVersionStage")
        return "{}; repair staging label cleanup failed ({})".format(error, cleanup_error), stage, None
    return error, stage, None


def create_repair_receipt(region, name, arn, version):
    """Write protected evidence of a newly created secret version and return its path."""
    root = os.path.join(os.path.expanduser("~"), ".hpc-secrets-rollout")
    directory = None
    try:
        try:
            os.mkdir(root, 0o700)
        except FileExistsError:
            pass
        root_info = os.lstat(root)
        if not stat.S_ISDIR(root_info.st_mode) or stat.S_ISLNK(root_info.st_mode):
            raise ToolError("The repair receipt directory is not a real directory")
        check_owner_only(root, root_info, "chmod 700 " + root)
        directory = tempfile.mkdtemp(prefix="repair-", dir=root)
        path = os.path.join(directory, "receipt.json")
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL |
                             getattr(os, "O_NOFOLLOW", 0), 0o600)
        with os.fdopen(descriptor, "w") as receipt_file:
            json.dump({"region": region, "name": name, "arn": arn, "version": version},
                      receipt_file)
            receipt_file.flush()
            os.fsync(receipt_file.fileno())
        return path
    except ToolError:
        raise
    except OSError as e:
        if directory and os.path.exists(directory):
            try:
                shutil.rmtree(directory)
            except OSError:
                raise ToolError("A protected repair receipt could not be written ({}); remove "
                                "the protected directory {}".format(type(e).__name__, directory))
        raise ToolError("A protected repair receipt could not be written ({})"
                        .format(type(e).__name__))


def read_repair_receipt(path):
    """Read a repair receipt only from an owner-only regular file in an owner-only directory."""
    directory = os.path.dirname(os.path.abspath(path))
    root = os.path.dirname(directory)
    try:
        if (os.path.basename(root) != ".hpc-secrets-rollout"
                or not os.path.basename(directory).startswith("repair-")
                or os.path.basename(path) != "receipt.json"):
            raise ToolError("The repair receipt is not in the expected protected location")
        root_info = os.lstat(root)
        if not stat.S_ISDIR(root_info.st_mode) or stat.S_ISLNK(root_info.st_mode):
            raise ToolError("The repair receipt root is not a real directory")
        check_owner_only(root, root_info, "chmod 700 " + root)
        directory_info = os.lstat(directory)
        if not stat.S_ISDIR(directory_info.st_mode) or stat.S_ISLNK(directory_info.st_mode):
            raise ToolError("The repair receipt directory is not a real directory")
        check_owner_only(directory, directory_info, "chmod 700 " + directory)
        info = os.lstat(path)
        if not stat.S_ISREG(info.st_mode) or stat.S_ISLNK(info.st_mode):
            raise ToolError("The repair receipt is not a regular file")
        check_owner_only(path, info, "chmod 600 " + path)
        descriptor = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
        with os.fdopen(descriptor) as receipt_file:
            opened_info = os.fstat(receipt_file.fileno())
            if (opened_info.st_dev, opened_info.st_ino) != (info.st_dev, info.st_ino):
                raise ToolError("The repair receipt changed while it was being read")
            receipt = json.load(receipt_file)
    except ToolError:
        raise
    except (OSError, ValueError, TypeError) as e:
        raise ToolError("The repair receipt could not be read ({})".format(type(e).__name__))
    if (not isinstance(receipt, dict) or set(receipt) != {"region", "name", "arn", "version"}
            or not all(isinstance(receipt[key], str) and receipt[key]
                       for key in ("region", "name", "arn", "version"))):
        raise ToolError("The repair receipt has an invalid format")
    return receipt


def remove_repair_receipt(path, expected):
    """Remove a verified receipt and its private per-repair directory after successful repair."""
    receipt = read_repair_receipt(path)
    if receipt != expected:
        raise ToolError("The repair receipt changed before it could be removed")
    directory = os.path.dirname(os.path.abspath(path))
    if (os.path.basename(directory).startswith("repair-")
            and os.path.basename(os.path.dirname(directory)) == ".hpc-secrets-rollout"):
        try:
            os.unlink(path)
            os.rmdir(directory)
        except OSError as e:
            raise ToolError("The repair succeeded, but its receipt could not be removed ({})"
                            .format(type(e).__name__))


def _write_secret(aws, arguments, values):
    """Run a Secrets Manager write from an owner-only temporary file and remove it afterwards."""
    try:
        directory = tempfile.mkdtemp(prefix="hpc-secret-")
    except OSError as e:
        raise ToolError("No temporary directory could be created ({})".format(type(e).__name__))
    try:
        path = os.path.join(directory, "secret.json")
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "w") as secret_file:
            json.dump(values, secret_file)
        return aws.run(arguments + ["--secret-string", "file://" + path])
    except OSError as e:
        raise ToolError("The secret file could not be written ({})".format(type(e).__name__))
    finally:
        shutil.rmtree(directory, ignore_errors=True)
        if os.path.exists(directory):
            raise ToolError("The temporary directory {} holding the secret could not be removed: "
                            "delete it now".format(directory))
