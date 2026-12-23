"""Test support: runs the tools against the fake AWS CLI (fake_aws.py) on the PATH."""

import contextlib
import io
import json
import os
import shutil
import stat
import sys
import tempfile
import unittest

TESTS_DIR = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(TESTS_DIR))

# The test workspace (holds the executable fake "aws"): under target/, as CI mounts /tmp noexec.
TARGET_DIR = os.path.join(os.path.dirname(TESTS_DIR), "target")


class FakeAwsTestCase(unittest.TestCase):
    """Puts a fake "aws" first on the PATH, with its state in a temporary directory, and sends the
    tools' temporary files to a directory the tests can check is left empty."""

    def setUp(self):
        os.makedirs(TARGET_DIR, exist_ok=True)
        self.work = tempfile.mkdtemp(prefix="hpc-secrets-test-", dir=TARGET_DIR)
        self.addCleanup(shutil.rmtree, self.work, True)
        self.home = os.path.join(self.work, "home")
        os.mkdir(self.home)
        self.patch_env("HOME", self.home)
        bin_dir = os.path.join(self.work, "bin")
        os.mkdir(bin_dir)
        shim = os.path.join(bin_dir, "aws")
        with open(shim, "w") as f:
            f.write('#!/bin/sh\nexec "{}" "{}" "$@"\n'.format(sys.executable,
                                                          os.path.join(TESTS_DIR, "fake_aws.py")))
        os.chmod(shim, stat.S_IRWXU)
        self.state_path = os.path.join(self.work, "state.json")
        self.set_state({})
        self.tool_tmp = os.path.join(self.work, "tmp")
        os.mkdir(self.tool_tmp)
        self.patch_env("PATH", bin_dir + os.pathsep + os.environ["PATH"])
        self.patch_env("FAKE_AWS_STATE", self.state_path)
        previous_tempdir = tempfile.tempdir
        tempfile.tempdir = self.tool_tmp
        self.addCleanup(setattr, tempfile, "tempdir", previous_tempdir)

    def patch_env(self, name, value):
        previous = os.environ.get(name)
        os.environ[name] = value
        self.addCleanup(lambda: os.environ.pop(name, None) if previous is None
                        else os.environ.__setitem__(name, previous))

    def set_state(self, state):
        with open(self.state_path, "w") as f:
            json.dump(state, f)

    def state(self):
        with open(self.state_path) as f:
            return json.load(f)

    def put_secret(self, name, values, version="v-existing"):
        state = self.state()
        text = values if isinstance(values, str) else json.dumps(values)
        state.setdefault("secrets", {})[name] = {"SecretString": text, "VersionId": version}
        self.set_state(state)

    def update_state(self, **changes):
        state = self.state()
        state.update(changes)
        self.set_state(state)

    def run_main(self, main, argv, **kwargs):
        """Run a tool's main; return (exit status, stdout, stderr)."""
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                status = main(argv, **kwargs)
            except SystemExit as e:
                status = e.code
        return status, out.getvalue(), err.getvalue()

    def assert_not_in_output(self, values, *outputs):
        """Assert no value appears in the outputs, the AWS CLI arguments or the tools' temp dir."""
        argv = json.dumps([call["argv"] for call in self.state().get("calls", [])])
        for value in values:
            for text in outputs + (argv,):
                self.assertNotIn(value, text)
        self.assertEqual([], os.listdir(self.tool_tmp))


def prompter(*entries):
    """A getpass stand-in returning the entries in order; fails the test if asked for more."""
    remaining = list(entries)

    def prompt(_):
        if not remaining:
            raise AssertionError("unexpected prompt")
        entry = remaining.pop(0)
        if isinstance(entry, BaseException):
            raise entry
        return entry
    return prompt
