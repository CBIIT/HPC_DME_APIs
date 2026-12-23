"""Tests of hpc_secret_provision.py against the fake AWS CLI."""

import getpass
import json
import os
import re
import stat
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
        return [call for call in self.state().get("calls", [])
                if call["argv"][1] == "create-secret"]

    def puts(self):
        return [call for call in self.state().get("calls", [])
                if call["argv"][1] == "put-secret-value"]

    def failed_create_receipt(self):
        self.update_state(corrupt_on_create=True)
        status, _, err = self.provision(USER, USER, PASSWORD, PASSWORD)
        self.assertEqual(1, status)
        match = re.search(r"--repair-receipt (\S+)", err)
        self.assertIsNotNone(match, err)
        return match.group(1), err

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
        self.assertIn("read-back verification found different values", err)
        self.assertIn("arn:aws:secretsmanager:us-east-1:123456789012:secret:DEV/TRINO-fake", err)
        self.assertIn("version v-created", err)
        self.assertIn("--repair-version v-created", err)
        receipt_path = re.search(r"--repair-receipt (\S+)", err).group(1)
        self.assertEqual("0o600", oct(stat.S_IMODE(os.stat(receipt_path).st_mode)))
        self.assertEqual("0o700", oct(stat.S_IMODE(os.stat(os.path.dirname(receipt_path)).st_mode)))
        with open(receipt_path) as receipt_file:
            receipt = json.load(receipt_file)
        self.assertEqual({"region": "us-east-1", "name": NAME,
                          "arn": "arn:aws:secretsmanager:us-east-1:123456789012:secret:DEV/TRINO-fake",
                          "version": "v-created"}, receipt)
        self.assert_not_in_output([USER, PASSWORD], "", err)

    def test_invalid_created_secret_readback_reports_guarded_repair_version(self):
        self.update_state(invalid_on_create=True)

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD)

        self.assertEqual(1, status)
        self.assertIn("invalid secret: it is not valid JSON", err)
        self.assertIn("version v-created", err)
        self.assertIn("--repair-version v-created", err)
        self.assertIn("--repair-receipt ", err)
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_invalid_oracle_and_jwt_key_values_stop_before_creation(self):
        cases = (
            ("DEV/ORACLE", "username,password,key",
             (USER, USER, PASSWORD, PASSWORD, "short", "short"),
             "AES key length"),
            ("DEV/JWT", "key", ("invalid-jwt-key", "invalid-jwt-key"), "valid Base64 JWT key"),
        )
        for name, fields, entries, expected in cases:
            with self.subTest(name=name):
                self.set_state({})
                args = ["--region", "us-east-1", "--name", name, "--fields", fields]
                status, out, err = self.provision(*entries, args=args)
                self.assertEqual(1, status)
                self.assertIn(expected, err)
                self.assertEqual([], self.creates())
                self.assert_not_in_output(list(entries), out, err)

    def test_unpadded_jwt_key_is_preserved_when_provisioned(self):
        key = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY"
        status, out, err = self.provision(key, key, args=[
            "--region", "us-east-1", "--name", "DEV/JWT", "--fields", "key"])

        self.assertEqual(0, status, err)
        self.assertEqual({"key": key}, json.loads(self.state()["secrets"]["DEV/JWT"]["SecretString"]))
        self.assert_not_in_output([key], out, err)

    def test_repair_uses_hidden_owner_only_file_and_verifies_new_version(self):
        receipt_path, _ = self.failed_create_receipt()
        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(0, status, err)
        self.assertIn("REPAIRED DEV/TRINO (version v-repaired): read back and verified", out)
        self.assertEqual(VALUES, __import__("json").loads(self.state()["secrets"][NAME]["SecretString"]))
        self.assertFalse(os.path.exists(receipt_path))
        self.assertFalse(os.path.exists(os.path.dirname(receipt_path)))
        put = self.puts()[0]
        self.assertEqual("0o600", put["file_mode"])
        self.assertEqual("0o700", put["dir_mode"])
        self.assertFalse(os.path.exists(put["dir"]))
        self.assertNotIn("RepairStage", self.state()["secrets"][NAME])
        promote = next(call for call in self.state()["calls"]
                       if call["argv"][1] == "update-secret-version-stage"
                       and "--move-to-version-id" in call["argv"])
        self.assertEqual("v-created", promote["argv"][promote["argv"].index("--remove-from-version-id") + 1])
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_repair_refuses_a_changed_version_before_prompting(self):
        receipt_path, _ = self.failed_create_receipt()
        self.put_secret(NAME, VALUES, version="v-rotated")

        status, out, err = self.provision(args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("is not at the version and ARN recorded by the failed create; refusing repair", err)
        self.assertEqual([], self.puts())
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_repair_refuses_a_version_changed_while_entering_values(self):
        receipt_path, _ = self.failed_create_receipt()
        entries = [USER, USER, PASSWORD, PASSWORD]

        def prompt(_):
            if len(entries) == 3:
                self.put_secret(NAME, {"username": "rotated-user", "password": "rotated-pass"},
                                version="v-rotated")
            return entries.pop(0)

        status, out, err = self.run_main(hpc_secret_provision.main,
                                         ARGS + ["--repair-version", "v-created",
                                                 "--repair-receipt", receipt_path], prompt=prompt)

        self.assertEqual(1, status)
        self.assertIn("changed while entering values; refusing repair", err)
        self.assertEqual([], self.puts())
        self.assert_not_in_output([USER, PASSWORD, "rotated-user", "rotated-pass"], out, err)

    def test_repair_does_not_overwrite_rotation_between_read_and_promotion(self):
        receipt_path, _ = self.failed_create_receipt()
        self.update_state(rotate_before_promotion=True)

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("could not be repaired: InvalidRequestException", err)
        secret = self.state()["secrets"][NAME]
        self.assertEqual("v-rotated", secret["VersionId"])
        self.assertEqual({"username": "rotated-user", "password": "rotated-pass"},
                         json.loads(secret["SecretString"]))
        self.assertNotIn("PendingVersionId", secret)
        self.assertNotIn("PendingSecretString", secret)
        self.assert_not_in_output([USER, PASSWORD, "rotated-user", "rotated-pass"], out, err)

    def test_repair_cleans_pending_version_when_promotion_is_rejected(self):
        receipt_path, _ = self.failed_create_receipt()
        self.update_state(fail={"promote": "InvalidRequestException"})

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("could not be repaired: InvalidRequestException", err)
        secret = self.state()["secrets"][NAME]
        self.assertEqual("v-created", secret["VersionId"])
        self.assertNotIn("PendingVersionId", secret)
        self.assertNotIn("PendingSecretString", secret)
        self.assertNotIn("PendingStage", secret)

    def test_repair_reports_staging_label_cleanup_failure_after_verified_promotion(self):
        receipt_path, _ = self.failed_create_receipt()
        self.update_state(fail={"cleanup": "AccessDeniedException"})

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(0, status, err)
        self.assertIn("WARNING: remove temporary staging label HPCREPAIR-", out)
        self.assertEqual(VALUES, json.loads(self.state()["secrets"][NAME]["SecretString"]))
        self.assertIn("RepairStage", self.state()["secrets"][NAME])
        self.assertFalse(os.path.exists(receipt_path))

    def test_repair_write_failure_stops_without_leaking_values(self):
        receipt_path, _ = self.failed_create_receipt()
        self.update_state(fail={"put": "AccessDeniedException"})

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("could not be repaired: AccessDeniedException", err)
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_repair_readback_mismatch_stops_without_leaking_values(self):
        receipt_path, _ = self.failed_create_receipt()
        self.update_state(corrupt_on_put=True)

        status, out, err = self.provision(USER, USER, PASSWORD, PASSWORD,
                                          args=ARGS + ["--repair-version", "v-created",
                                                       "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("repair could not be verified", err)
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_existing_secret_version_without_receipt_cannot_be_repaired(self):
        self.put_secret(NAME, VALUES, version="v-existing")

        status, out, err = self.provision(args=ARGS + ["--repair-version", "v-existing"])

        self.assertEqual(2, status)
        self.assertIn("--repair-version and --repair-receipt must be provided together", err)
        self.assertEqual([], self.puts())
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_repair_receipt_must_match_requested_name(self):
        receipt_path, _ = self.failed_create_receipt()

        status, out, err = self.provision(
            args=["--region", "us-east-1", "--name", "DEV/AWS", "--fields", "username,password",
                  "--repair-version", "v-created", "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("The repair receipt does not match the requested secret, region and version", err)
        self.assertEqual([], self.puts())
        self.assert_not_in_output([USER, PASSWORD], out, err)

    def test_repair_refuses_receipt_accessible_to_other_users(self):
        receipt_path, _ = self.failed_create_receipt()
        os.chmod(receipt_path, 0o644)

        status, out, err = self.provision(
            args=ARGS + ["--repair-version", "v-created", "--repair-receipt", receipt_path])

        self.assertEqual(1, status)
        self.assertIn("allow access to its owner only", err)
        self.assertEqual([], self.puts())
        self.assert_not_in_output([USER, PASSWORD], out, err)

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
