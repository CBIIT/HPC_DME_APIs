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
import json
import os
import re
import signal
import shutil
import subprocess
import tempfile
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

    def __init__(self, status, values=None, version=None, reason=None):
        self.status = status
        self.values = values
        self.version = version
        self.reason = reason


class AwsCli(object):
    """Runs AWS CLI commands (the "aws" executable on the PATH)."""

    def run(self, args):
        """Run "aws <args>" and return (exit status, stdout, stderr)."""
        try:
            completed = subprocess.run(["aws"] + list(args), stdout=subprocess.PIPE,
                                       stderr=subprocess.PIPE, universal_newlines=True)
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


def parse_secret(text, fields):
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
        problem = value_problem(secret[field])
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
    try:
        response = json.loads(stdout)
        text = response.get("SecretString")
        if text is None:
            raise ToolError("is a binary secret (a JSON string is required)")
        values = parse_secret(text, fields)
    except (ValueError, AttributeError):
        return SecretRead("error", reason="unexpected AWS CLI output")
    except ToolError as e:
        return SecretRead("error", reason="invalid secret: it " + str(e))
    return SecretRead("found", values=values, version=response.get("VersionId"))


def create_secret(aws, region, name, description, values):
    """Create a secret from values written to an owner-only file in a new owner-only directory,
    which is removed afterwards. Returns None when created, else the AWS error. Raises ToolError
    if the file can't be written or removed."""
    try:
        directory = tempfile.mkdtemp(prefix="hpc-secret-")
    except OSError as e:
        raise ToolError("No temporary directory could be created ({})".format(type(e).__name__))
    try:
        path = os.path.join(directory, "secret.json")
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "w") as secret_file:
            json.dump(values, secret_file)
        status, _, stderr = aws.run(["secretsmanager", "create-secret", "--region", region,
                                     "--name", name, "--description", description,
                                     "--secret-string", "file://" + path])
    except OSError as e:
        raise ToolError("The secret file could not be written ({})".format(type(e).__name__))
    finally:
        shutil.rmtree(directory, ignore_errors=True)
        if os.path.exists(directory):
            raise ToolError("The temporary directory {} holding the secret could not be removed: "
                            "delete it now".format(directory))
    return None if status == 0 else aws_error(status, stderr, "CreateSecret")
