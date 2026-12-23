"""Tests of hpc_secrets_common.py (secret format checks match HpcSecretsProxyImpl)."""

import getpass
import unittest
import warnings

import support  # noqa: F401 (puts the tools on sys.path)
from hpc_secrets_common import (UNRECOGNIZED_AWS_ERROR, ToolError, aws_error, parse_fields,
                                parse_secret, prompt_hidden, system_fields, system_value_problem,
                                validate_secret_name)

FIELDS = ["username", "password"]


class ParseSecretTest(unittest.TestCase):

    def assert_rejected(self, text, reason, fields=FIELDS):
        with self.assertRaises(ToolError) as context:
            parse_secret(text, fields)
        self.assertIn(reason, str(context.exception))
        return str(context.exception)

    def test_values_are_returned_verbatim(self):
        self.assertEqual({"username": " u s", "password": 'p"/=+ '},
                         parse_secret('{"username":" u s","password":"p\\"/=+ "}', FIELDS))

    def test_invalid_secrets_are_rejected_without_values(self):
        self.assert_rejected("not json", "is not valid JSON")
        self.assert_rejected('["a"]', "is not a JSON object")
        self.assert_rejected('{"username":"u"}', "is missing key: password")
        self.assert_rejected('{"username":"u","password":7}', "is not a string for key: password")
        self.assert_rejected('{"username":"u","password":""}', "is empty for key: password")
        self.assert_rejected('{"username":" \\t","password":"p"}', "is blank for key: username")
        self.assert_rejected('{"username":"u","password":" < Configure Me > "}',
                             "is the placeholder < Configure Me > for key: password")
        self.assert_rejected('{"username":"u","username":"v","password":"p"}', "duplicate key")
        message = self.assert_rejected('{"username":"u","password":"p","hunter2":"x"}',
                                       "unexpected key")
        self.assertNotIn("hunter2", message)


class NamesAndErrorsTest(unittest.TestCase):

    def test_secret_name(self):
        self.assertEqual(["DEV", "ORACLE"], validate_secret_name("DEV/ORACLE"))
        for name in ["DEV", "DEV/ORACLE/X", "< Configure Me >/ORACLE", "DEV/"]:
            with self.assertRaises(ToolError):
                validate_secret_name(name)

    def test_fields(self):
        self.assertEqual(["username", "password", "key"], parse_fields("username, password,key"))
        for text in ["", "user", "key,key"]:
            with self.assertRaises(ToolError):
                parse_fields(text)

    def test_aws_error_reports_only_recognized_codes_of_the_operation(self):
        line = "\nAn error occurred ({}) when calling the {} operation: x\n"
        self.assertEqual("AccessDeniedException", aws_error(
            254, line.format("AccessDeniedException", "GetSecretValue"), "GetSecretValue"))
        self.assertEqual("ThrottlingException", aws_error(
            254, "An error occurred (ThrottlingException) when calling the GetSecretValue operation "
                 "(reached max retries: 2): Rate exceeded", "GetSecretValue"))
        not_found = line.format("ResourceNotFoundException", "GetSecretValue")
        for status, stderr in [
                (254, ""), (253, "\nUnable to locate credentials.\n"),
                (255, "Error when retrieving credentials from custom-process: AKIAEXAMPLE secretvalue"),
                (254, line.format("hunter2", "GetSecretValue")),
                (255, not_found),  # AWS CLI v1 or another failure: not a service error
                (254, "helper: secretvalue" + not_found),
                (254, not_found + "helper: secretvalue\n"),
                (254, line.format("ResourceNotFoundException", "CreateSecret"))]:
            with self.subTest(status=status, stderr=stderr):
                self.assertEqual(UNRECOGNIZED_AWS_ERROR, aws_error(status, stderr, "GetSecretValue"))

    def test_system_fields(self):
        self.assertEqual(["username", "password"], system_fields("TRINO", ["password", "username"]))
        for system, fields, message in [("AWS", ["username"], "must have exactly the fields username,password"),
                                        ("TRINO", ["username", "password", "key"], "must have exactly"),
                                        ("OTHER", ["key"], "Unknown system 'OTHER'")]:
            with self.assertRaises(ToolError) as raised:
                system_fields(system, fields)
            self.assertIn(message, str(raised.exception))

    def test_jwt_validation_accepts_unpadded_base64(self):
        key = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY"
        self.assertIsNone(system_value_problem("JWT", "key", key))

    def test_prompt_hidden_stops_before_echoed_fallback_input(self):
        read = []

        def getpass_without_terminal(text):
            # As getpass.fallback_getpass: warn, then read with echo.
            warnings.warn("Can not control echo on the terminal.", getpass.GetPassWarning)
            read.append(text)
            return "echoed-secret-value"

        with self.assertRaises(ToolError) as raised:
            prompt_hidden(getpass_without_terminal, "password: ")
        self.assertIn("interactive terminal", str(raised.exception))
        self.assertEqual([], read)
        self.assertEqual("value", prompt_hidden(lambda text: "value", "password: "))


if __name__ == "__main__":
    unittest.main()
