"""Tests of hpc_secrets_cleanup.py."""

import os
import stat
import unittest

from support import FakeAwsTestCase

import hpc_secrets_cleanup

SECRET = "oracle-pass-value"


class CleanupTest(FakeAwsTestCase):

    def setUp(self):
        super().setUp()
        self.base = os.path.join(self.work, "tomcat")
        self.external = os.path.join(self.base, "conf", "hpc-server", "hpc-server.properties")
        os.makedirs(os.path.dirname(self.external))
        self.backups = os.path.join(self.work, "backups")

    def write_external(self, text, mode=0o640):
        with open(self.external, "w") as f:
            f.write(text)
        os.chmod(self.external, mode)

    def run_cleanup(self, *argv):
        return self.run_main(hpc_secrets_cleanup.main, list(argv))

    def backup(self):
        return self.run_cleanup("backup", "--catalina-base", self.base, "--backup-dir", self.backups)

    def check(self, *extra):
        return self.run_cleanup("check", "--catalina-base", self.base, "--prefix", "DEV",
                                "--region", "us-east-1", *extra)

    def test_backup_is_owner_only_whatever_the_source_mode(self):
        content = "hpc.dao.oracle.password=" + SECRET + "\n"
        self.write_external(content, 0o644)
        # A permissive umask must not widen the backup's modes.
        self.addCleanup(os.umask, os.umask(0o022))

        status, out, err = self.backup()

        self.assertEqual(0, status, err)
        self.assertEqual(0o700, stat.S_IMODE(os.stat(self.backups).st_mode))
        [name] = os.listdir(self.backups)
        path = os.path.join(self.backups, name)
        self.assertEqual(0o600, stat.S_IMODE(os.stat(path).st_mode))
        with open(path) as f:
            self.assertEqual(content, f.read())
        self.assertIn("PASS: backed up {} to {} (mode 600)".format(self.external, path), out)
        self.assertNotIn(SECRET, out + err)

    def test_backup_stops_on_unprotected_directory(self):
        self.write_external("x=1\n")
        os.mkdir(self.backups, 0o700)
        os.chmod(self.backups, 0o750)

        status, out, err = self.backup()

        self.assertEqual(1, status)
        self.assertIn("has mode 750: allow access to its owner only", err)
        self.assertEqual([], os.listdir(self.backups))

    def test_backup_stops_on_symlinked_directory(self):
        self.write_external("x=1\n")
        target = os.path.join(self.work, "elsewhere")
        os.mkdir(target, 0o700)
        os.symlink(target, self.backups)

        status, out, err = self.backup()

        self.assertEqual(1, status)
        self.assertIn("is not a directory", err)
        self.assertEqual([], os.listdir(target))

    def test_check_finds_keys_as_the_app_parses_them(self):
        self.write_external("hpc.integration.secrets.environmentPrefix=DEV\n"
                            "hpc.integration.secrets.region=us-east-1\n"
                            "hpc.dao.oracle.url=x\n"
                            "hpc.dao.oracle.passw\\u006frd=" + SECRET + "\n"
                            "hpc.integration.ldap.user\\\n    name : ldap-user-value\n"
                            "hpc.service.systemAccount.aws.region\n")

        status, out, err = self.check()

        self.assertEqual(1, status)
        self.assertIn("still sets hpc.dao.oracle.password, hpc.integration.ldap.username, "
                      "hpc.service.systemAccount.aws.region", err)
        self.assertNotIn(SECRET, out + err)
        self.assertNotIn("ldap-user-value", out + err)

    def test_check_passes_without_the_keys(self):
        self.write_external("# hpc.dao.oracle.password=old\n"
                            "hpc.integration.secrets.environmentPrefix=DEV\n"
                            "hpc.integration.secrets.region=us-east-1\n")

        status, out, err = self.check()

        self.assertEqual(0, status, err)
        self.assertIn("sets none of the 7 removed keys and has the expected prefix and region", out)

    def test_check_requires_expected_prefix_and_region(self):
        for properties in (
                "hpc.integration.secrets.region=us-east-1\n",
                "hpc.integration.secrets.environmentPrefix=DEV\n",
                "hpc.integration.secrets.environmentPrefix=DEV\n"
                "hpc.integration.secrets.region=us-west-2\n",
                "hpc.integration.secrets.environmentPrefix=< Configure Me >\n"
                "hpc.integration.secrets.region=us-east-1\n"):
            with self.subTest(properties):
                self.write_external(properties)
                status, out, err = self.check()
                self.assertEqual(1, status)
                self.assertIn("invalid settings", err)
                self.assertNotIn("< Configure Me >", out + err)

    def test_check_validates_prefix_argument(self):
        self.write_external("hpc.integration.secrets.environmentPrefix=DEV\n"
                            "hpc.integration.secrets.region=us-east-1\n")
        status, out, err = self.run_cleanup("check", "--catalina-base", self.base,
                                            "--prefix", "DE V", "--region", "us-east-1")
        self.assertEqual(2, status)
        self.assertIn("Invalid secret name", err)

    def test_check_stops_on_missing_file(self):
        status, out, err = self.check()

        self.assertEqual(1, status)
        self.assertIn("can't be read (FileNotFoundError)", err)


if __name__ == "__main__":
    unittest.main()
