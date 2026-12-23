"""Tests of hpc_secret_provision.py against the fake AWS CLI."""

import getpass
import os
import signal
import unittest
import warnings
from unittest import mock

from support import FakeAwsTestCase, prompter

import hpc_secret_provision

NAME = "DEV/TRINO"
ARGS = ["--region", "us-east-1", "--name", NAME, "--fields", "username,password"]
USER, PASSWORD = "trino-user-value", "trino-pass-value"
VALUES = {"username": USER, "password": PASSWORD}


class ProvisionTest(FakeAwsTestCase):

    def provision(self, *entries, args=ARGS):
        return self.run_main(hpc_secret_provision.main, args, prompt=prompter(*entries))

    def creates(self):
        return [call for call in self.state()["calls"] if call["argv"][1] == "create-secret"]

    def test_creates_absent_secret_from_owner_only_file_and_verifies_it(self):
        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(0, status, err)
        self.assertIn("CREATED DEV/TRINO (version v-created): read back and verified", out)
        self.assertEqual(VALUES, __import__("json").loads(self.state()["secrets"][NAME]["SecretString"]))
        create = self.creates()[0]
        self.assertEqual("0o600", create["file_mode"])
        self.assertEqual("0o700", create["dir_mode"])
        self.assertFalse(os.path.exists(create["dir"]))
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_existing_secret_with_same_values_is_not_changed(self):
        self.put_secret(NAME, VALUES)

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(0, status, err)
        self.assertIn("EXISTS DEV/TRINO (version v-existing): holds the values entered", out)
        self.assertEqual([], self.creates())
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_existing_secret_with_other_values_stops_and_is_not_changed(self):
        self.put_secret(NAME, {"username": USER, "password": "other-pass-value"})

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("STOPPED: DEV/TRINO exists with other values than entered", err)
        self.assertEqual([], self.creates())
        self.assert_not_in_output([USER, PASSWORD, "other-pass-value"], out, err)

    def test_invalid_existing_secret_stops_before_prompting(self):
        for secret, reason in [({"username": USER, "password": "< Configure Me >"},
                                "placeholder < Configure Me > for key: password"),
                               ({"username": USER, "password": PASSWORD, "secret-key-name": "x"},
                                "unexpected key"),
                               ('{"username":"a","username":"b","password":"p"}', "duplicate key")]:
            self.put_secret(NAME, secret)

            status, out, err = self.provision()

            self.assertEqual(1, status)
            self.assertIn("could not be read: invalid secret", err)
            self.assertIn(reason, err)
            self.assertNotIn("secret-key-name", err)

    def test_read_error_stops_before_prompting(self):
        self.update_state(fail={"get": "AccessDeniedException"})

        status, _, err = self.provision()

        self.assertEqual(1, status)
        self.assertIn("STOPPED: DEV/TRINO could not be read: AccessDeniedException", err)
        self.assertEqual([], self.creates())

    def test_unrecognized_read_error_is_not_absent_and_not_shown(self):
        not_found = "\nAn error occurred (ResourceNotFoundException) when calling the GetSecretValue operation: x\n"
        for status, stderr in [(255, not_found),
                               (254, "credential helper: hunter2-value" + not_found),
                               (254, "\nAn error occurred (hunter2) when calling the GetSecretValue operation: x\n")]:
            with self.subTest(status=status, stderr=stderr):
                self.update_state(raw_get={"status": status, "stderr": stderr})

                status, out, err = self.provision()

                self.assertEqual(1, status)
                self.assertIn("STOPPED: DEV/TRINO could not be read: AWS CLI error that is not a "
                              "recognized AWS service error", err)
                self.assert_not_in_output(["hunter2"], out, err)
        self.assertEqual([], self.creates())

    def test_create_failure_stops_and_removes_the_file(self):
        self.update_state(fail={"create": "AccessDeniedException"})

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("STOPPED: DEV/TRINO could not be created: AccessDeniedException", err)
        self.assertNotIn("CREATED", out)
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_concurrently_created_secret_is_verified(self):
        self.update_state(create_exists_race=True)

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(0, status, err)
        self.assertIn("EXISTS DEV/TRINO", out)

    def test_read_back_with_other_values_stops(self):
        self.update_state(corrupt_on_create=True)

        status, _, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("was created but holds other values than entered", err)

    def test_differing_entries_stop_without_creating(self):
        status, out, err = self.provision(USER, USER, PASSWORD, "typo-pass-value")

        self.assertEqual(1, status)
        self.assertIn("The two entries for password differ", err)
        self.assertEqual([], self.creates())
        self.assert_not_in_output([PASSWORD, "typo-pass-value"], out, err)

    def test_blank_or_placeholder_entry_stops_without_creating(self):
        for value, problem in [("  ", "is blank"), ("< Configure Me >", "is the placeholder")]:
            status, _, err = self.provision(USER, USER, value, value)

            self.assertEqual(1, status)
            self.assertIn("The value entered for password " + problem, err)
        self.assertEqual([], self.creates())

    def test_ctrl_c_stops(self):
        status, _, err = self.provision(USER, KeyboardInterrupt())

        self.assertEqual(1, status)
        self.assertIn("STOPPED: cancelled", err)
        self.assertEqual([], self.creates())

    def test_sigterm_runs_temporary_secret_file_cleanup(self):
        class TerminatingAws(object):
            def __init__(self, signum):
                self.signum = signum
                self.calls = 0

            def run(self, _arguments):
                self.calls += 1
                if self.calls == 1:
                    return 254, "", ("\nAn error occurred (ResourceNotFoundException) when calling "
                                      "the GetSecretValue operation: fake\n")
                os.kill(os.getpid(), self.signum)

        for signum in (signal.SIGTERM, signal.SIGHUP):
            with self.subTest(signum=signum):
                status, out, err = self.run_main(
                    hpc_secret_provision.main, ARGS, prompt=prompter(USER, USER, PASSWORD, PASSWORD),
                    aws=TerminatingAws(signum))

                self.assertEqual(1, status)
                self.assertIn("STOPPED: cancelled (signal {})".format(signum), err)
                self.assertEqual([], os.listdir(self.tool_tmp))
                self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_invalid_arguments(self):
        for args, message in [(["--region", "r", "--name", "DEV/A/B", "--fields", "username"],
                               "Invalid secret name"),
                              (["--region", "r", "--name", "DEV/AWS", "--fields", "username,user"],
                               "Invalid fields")]:
            status, _, err = self.provision(args=args)

            self.assertEqual(2, status)
            self.assertIn(message, err)
        status, _, _ = self.provision(args=["--name", NAME])
        self.assertEqual(2, status)
        self.assertEqual([], self.state().get("calls", []))

    def test_missing_aws_cli_stops(self):
        self.patch_env("PATH", self.work)

        status, _, err = self.provision()

        self.assertEqual(1, status)
        self.assertIn("The AWS CLI could not be run", err)

    def test_unwritable_secret_file_stops_without_creating(self):
        with mock.patch("hpc_secrets_common.os.fdopen", side_effect=OSError("disk full")):
            status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("STOPPED: The secret file could not be written (OSError)", err)
        self.assertEqual([], self.creates())
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_existing_secret_changed_while_entering_values_stops(self):
        self.put_secret(NAME, VALUES)
        entries = [USER, USER, PASSWORD, PASSWORD]

        def prompt(_):
            if len(entries) == 1:
                self.put_secret(NAME, {"username": USER, "password": "rotated-pass-value"}, "v-rotated")
            return entries.pop(0)

        status, out, err = self.run_main(hpc_secret_provision.main, ARGS, prompt=prompt)

        self.assertEqual(1, status)
        self.assertIn("STOPPED: DEV/TRINO exists with other values than entered", err)
        self.assertNotIn("EXISTS", out)
        self.assert_not_in_output([PASSWORD, "rotated-pass-value"], out, err)

    def test_echoed_input_fallback_stops_without_reading_a_value(self):
        def getpass_without_terminal(_):
            warnings.warn("Can not control echo on the terminal.", getpass.GetPassWarning)
            raise AssertionError("an echoed value was read")

        status, _, err = self.run_main(hpc_secret_provision.main, ARGS, prompt=getpass_without_terminal)

        self.assertEqual(1, status)
        self.assertIn("STOPPED: Input can't be hidden here", err)
        self.assertEqual([], self.creates())

    def test_field_set_other_than_the_systems_stops_before_any_aws_call(self):
        for name, fields in [("DEV/AWS", "username"), ("DEV/TRINO", "username,password,key"),
                             ("DEV/OTHER", "username,password")]:
            status, _, err = self.provision(args=["--region", "r", "--name", name, "--fields", fields])

            self.assertEqual(2, status)
            self.assertIn("must have exactly the fields" if name != "DEV/OTHER" else "Unknown system", err)
        self.assertEqual([], self.state().get("calls", []))

    def test_unremovable_secret_file_is_reported(self):
        with mock.patch("hpc_secrets_common.shutil.rmtree"):
            status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("holding the secret could not be removed: delete it now", err)
        self.assertNotIn("CREATED", out)


if __name__ == "__main__":
    unittest.main()
