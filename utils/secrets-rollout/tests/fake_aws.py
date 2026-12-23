#!/usr/bin/env python3
"""A fake "aws secretsmanager" CLI for the tests.

State is a JSON file named by FAKE_AWS_STATE:
  secrets: {name: {"SecretString": ..., "VersionId": ...}}
  fail:    {"get" | "create" | "put": "<AWS error code>"}  (fail every such call)
  create_exists_race: true  (create fails with ResourceExistsException after storing the secret)
  corrupt_on_create: true   (store other values than given)
  invalid_on_create: true   (store invalid JSON)
  corrupt_on_put: true      (store other values than given)
  raw_get: {"status": <exit status>, "stderr": "..."}  (every get fails with this output)
  calls:   every argv, AWS_PROFILE and working directory, and for secret writes the modes of the
           secret file and its directory
"""

import json
import os
import stat
import sys


def main(argv):
    state_path = os.environ["FAKE_AWS_STATE"]
    with open(state_path) as f:
        state = json.load(f)
    state.setdefault("calls", []).append({"argv": argv, "AWS_PROFILE": os.environ.get("AWS_PROFILE"),
                                          "cwd": os.getcwd()})
    options = dict(zip(argv[2::2], argv[3::2]))
    command = argv[1]
    fail = state.get("fail", {})
    secrets = state.setdefault("secrets", {})
    status = 0
    if command == "get-secret-value":
        name = options["--secret-id"]
        if "raw_get" in state:
            sys.stderr.write(state["raw_get"]["stderr"])
            status = state["raw_get"]["status"]
        elif "get" in fail:
            status = error(fail["get"], "GetSecretValue")
        elif name not in secrets:
            status = error("ResourceNotFoundException", "GetSecretValue")
        else:
            print(json.dumps(dict(secrets[name], Name=name, ARN=secrets[name].get(
                "ARN", "arn:aws:secretsmanager:us-east-1:123456789012:secret:{}-fake".format(name)))))
    elif command == "create-secret":
        name = options["--name"]
        path = options["--secret-string"][len("file://"):]
        state["calls"][-1]["file_mode"] = oct(stat.S_IMODE(os.stat(path).st_mode))
        state["calls"][-1]["dir_mode"] = oct(stat.S_IMODE(os.stat(os.path.dirname(path)).st_mode))
        state["calls"][-1]["dir"] = os.path.dirname(path)
        with open(path) as f:
            text = f.read()
        if state.get("corrupt_on_create"):
            text = json.dumps({key: "other" for key in json.loads(text)})
        if state.get("invalid_on_create"):
            text = "not-json"
        if "create" in fail:
            status = error(fail["create"], "CreateSecret")
        elif name in secrets:
            status = error("ResourceExistsException", "CreateSecret")
        else:
            arn = "arn:aws:secretsmanager:us-east-1:123456789012:secret:{}-fake".format(name)
            secrets[name] = {"SecretString": text, "VersionId": "v-created", "ARN": arn}
            print(json.dumps({"ARN": arn, "VersionId": "v-created"}))
            if state.get("create_exists_race"):
                status = error("ResourceExistsException", "CreateSecret")
    elif command == "put-secret-value":
        name = options["--secret-id"]
        path = options["--secret-string"][len("file://"):]
        state["calls"][-1]["file_mode"] = oct(stat.S_IMODE(os.stat(path).st_mode))
        state["calls"][-1]["dir_mode"] = oct(stat.S_IMODE(os.stat(os.path.dirname(path)).st_mode))
        state["calls"][-1]["dir"] = os.path.dirname(path)
        if "put" in fail:
            status = error(fail["put"], "PutSecretValue")
        elif name not in secrets:
            status = error("ResourceNotFoundException", "PutSecretValue")
        else:
            with open(path) as f:
                text = f.read()
            if state.get("corrupt_on_put"):
                text = json.dumps({key: "other" for key in json.loads(text)})
            secrets[name]["PendingSecretString"] = text
            secrets[name]["PendingVersionId"] = "v-repaired"
            secrets[name]["PendingStage"] = options["--version-stages"]
            if state.get("rotate_before_promotion"):
                secrets[name]["SecretString"] = json.dumps(
                    {"username": "rotated-user", "password": "rotated-pass"})
                secrets[name]["VersionId"] = "v-rotated"
            print(json.dumps({"VersionId": "v-repaired"}))
    elif command == "update-secret-version-stage":
        name = options["--secret-id"]
        stage = options["--version-stage"]
        if stage == "AWSCURRENT" and "promote" in fail:
            status = error(fail["promote"], "UpdateSecretVersionStage")
        elif name not in secrets:
            status = error("ResourceNotFoundException", "UpdateSecretVersionStage")
        elif stage == "AWSCURRENT":
            secret = secrets[name]
            if (secret.get("VersionId") != options.get("--remove-from-version-id")
                    or secret.get("PendingVersionId") != options.get("--move-to-version-id")):
                status = error("InvalidRequestException", "UpdateSecretVersionStage")
            else:
                secret["SecretString"] = secret.pop("PendingSecretString")
                secret["VersionId"] = secret.pop("PendingVersionId")
                secret["RepairStage"] = secret.pop("PendingStage")
        elif stage.startswith("HPCREPAIR-"):
            secret = secrets[name]
            if "cleanup" in fail:
                status = error(fail["cleanup"], "UpdateSecretVersionStage")
            elif secret.get("RepairStage") == stage:
                secret.pop("RepairStage", None)
            elif secret.get("PendingStage") == stage:
                secret.pop("PendingSecretString", None)
                secret.pop("PendingVersionId", None)
                secret.pop("PendingStage", None)
    else:
        status = error("InvalidRequestException", command)
    with open(state_path, "w") as f:
        json.dump(state, f)
    return status


def error(code, operation):
    print("\nAn error occurred ({}) when calling the {} operation: fake".format(code, operation),
          file=sys.stderr)
    return 254


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
