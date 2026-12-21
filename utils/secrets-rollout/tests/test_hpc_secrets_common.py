"""Tests of hpc_secrets_common.py (secret format checks match HpcSecretsProxyImpl)."""

import unittest

import support  # noqa: F401 (puts the tools on sys.path)
from hpc_secrets_common import (ToolError, aws_error, parse_fields, parse_secret,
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

    def test_aws_error(self):
        self.assertEqual("AccessDeniedException", aws_error(
            "\nAn error occurred (AccessDeniedException) when calling the GetSecretValue operation: x"))
        self.assertEqual("Unable to locate credentials.", aws_error("\nUnable to locate credentials.\n"))
        self.assertEqual(200, len(aws_error("x" * 500)))
        self.assertEqual("no error output", aws_error(""))


if __name__ == "__main__":
    unittest.main()
