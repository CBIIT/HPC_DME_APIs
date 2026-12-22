#!/usr/bin/env python3
"""A fake "aws secretsmanager" CLI for the tests.

State is a JSON file named by FAKE_AWS_STATE:
  secrets: {name: {"SecretString": ..., "VersionId": ...}}
  fail:    {"get" | "create": "<AWS error code>"}  (fail every such call)
  create_exists_race: true  (create fails with ResourceExistsException after storing the secret)
  corrupt_on_create: true   (store other values than given)
  raw_get: {"status": <exit status>, "stderr": "..."}  (every get fails with this output)
  calls:   every argv (appended), and for create the modes of the secret file and its directory
"""

import json
import os
import stat
import sys


def main(argv):
    state_path = os.environ["FAKE_AWS_STATE"]
    with open(state_path) as f:
        state = json.load(f)
    state.setdefault("calls", []).append({"argv": argv})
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
            print(json.dumps(dict(secrets[name], Name=name)))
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
        if "create" in fail:
            status = error(fail["create"], "CreateSecret")
        elif name in secrets:
            status = error("ResourceExistsException", "CreateSecret")
        else:
            secrets[name] = {"SecretString": text, "VersionId": "v-created"}
            if state.get("create_exists_race"):
                status = error("ResourceExistsException", "CreateSecret")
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
