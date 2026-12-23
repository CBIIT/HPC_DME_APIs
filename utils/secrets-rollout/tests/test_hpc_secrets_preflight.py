"""Tests of hpc_secrets_preflight.py against the fake AWS CLI and a fake /proc tree."""

import getpass
import os
import stat
import unittest
import warnings

from support import FakeAwsTestCase, prompter
import hpc_secrets_preflight
from hpc_secrets_preflight import main

ROLLOUT_KEY = "r" * 40
BASE_SUFFIX = "tomcat"
TOMCAT_UID = 1000
ORACLE_KEY = "0123456789abcdef"
JWT_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
APP_PROPERTY_NAMES = {
    "api": "hpc-server.properties",
    "scheduler": "hpc-scheduler.properties",
    "migration": "hpc-scheduler-migration.properties",
}

# The current values on the host (in the external file).
VALUES = {
    "hpc.dao.oracle.username": "ora-user-1",
    "hpc.dao.oracle.password": "ora-pass-1",
    "hpc.dao.oracle.encryptor.key": ORACLE_KEY,
    "hpc.integration.ldap.username": "ldap-user-1",
    "hpc.integration.ldap.password": "ldap-pass-1",
    "hpc.service.security.authenticationTokenSignatureKey": JWT_KEY,
}
SECRETS = {
    "DEV/ORACLE": {"username": "ora-user-1", "password": "ora-pass-1", "key": ORACLE_KEY},
    "DEV/LDAP": {"username": "ldap-user-1", "password": "ldap-pass-1"},
    "DEV/JWT": {"key": JWT_KEY},
}

# The bundled files of the previous and the new release.
PREVIOUS_BUNDLED = (
    "hpc.service.systemAccount.aws.region=us-east-1\n"
    "hpc.dao.oracle.username=irods\n"
    "hpc.dao.oracle.password=< Configure Me >\n"
    "hpc.dao.oracle.encryptor.key=***128-bit-key**\n"
    "hpc.integration.ldap.username=svc\n"
    "hpc.integration.ldap.password=< Configure Me >\n"
    "hpc.service.security.authenticationTokenSignatureKey=bundled\n"
)
NEW_BUNDLED = ("hpc.integration.secrets.region=us-east-1\n"
               "hpc.integration.secrets.environmentPrefix=< Configure Me >\n")


def properties(values):
    """Render a dict as a properties file."""
    return "".join("{}={}\n".format(key, value) for key, value in values.items())


class PreflightTest(FakeAwsTestCase):

    def setUp(self):
        super().setUp()
        self.base = os.path.join(self.work, BASE_SUFFIX)
        os.makedirs(os.path.join(self.base, "conf", "hpc-server"))
        self.proc = os.path.join(self.work, "proc")
        self.apps = [self.write_app(name, PREVIOUS_BUNDLED)
                     for name in ("api", "scheduler", "migration")]
        external = dict(VALUES)
        external["hpc.integration.secrets.environmentPrefix"] = "DEV"
        self.write_external(external)
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base, "-Xmx2g"], ["HOME=/home/t"])
        self.add_process("1", ["/sbin/init"], [], uid=0)
        # This tool runs as Tomcat's user. Only Tomcat's environment names the fake AWS CLI's state,
        # so a secret is read only if the AWS CLI runs with Tomcat's environment.
        self.uids = (TOMCAT_UID, TOMCAT_UID)
        os.environ.pop("FAKE_AWS_STATE")

    def write(self, path, text):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="iso-8859-1") as f:
            f.write(text)
        return path

    def write_app(self, name, text):
        return self.write(os.path.join(self.work, "webapps", name, APP_PROPERTY_NAMES[name]), text)

    def write_external(self, values):
        self.write(os.path.join(self.base, "conf", "hpc-server", "hpc-server.properties"),
                   properties(values))

    def add_process(self, pid, cmdline, environ, uid=TOMCAT_UID, real_uid=None, cwd=None):
        environ = list(environ) + ["FAKE_AWS_STATE=" + self.state_path]
        for name, entries in (("cmdline", cmdline), ("environ", environ)):
            self.write(os.path.join(self.proc, pid, name), "\0".join(entries) + "\0")
        self.write(os.path.join(self.proc, pid, "status"),
                   "Name:\tjava\nUid:\t{0}\t{1}\t{1}\t{1}\n".format(
                       uid if real_uid is None else real_uid, uid))
        cwd_path = os.path.join(self.proc, pid, "cwd")
        if os.path.lexists(cwd_path):
            os.unlink(cwd_path)
        os.symlink(cwd or self.work, cwd_path)

    def put_secrets(self, **changes):
        for name, values in SECRETS.items():
            values = dict(values)
            values.update(changes.get(name.split("/")[1], {}))
            self.put_secret(name, values, version="v-" + name.split("/")[1].lower())

    def run_check(self, *extra, prompts=(ROLLOUT_KEY,)):
        argv = ["--catalina-base", self.base, "--prefix", "DEV", "--region", "us-east-1"]
        argv += ["--api-properties", self.apps[0], "--scheduler-properties", self.apps[1],
                 "--migration-properties", self.apps[2]]
        status, out, err = self.run_main(main, argv + list(extra), prompt=prompter(*prompts),
                                         proc_root=self.proc, uids=self.uids)
        secret_values = [v for values in SECRETS.values() for v in values.values()]
        self.assert_not_in_output(list(VALUES.values()) + secret_values + [ROLLOUT_KEY], out, err)
        return status, out, err

    def digest(self, value):
        return hpc_secrets_preflight.digest(ROLLOUT_KEY, value)

    # Pass.

    def test_pass_without_secrets(self):
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertIn("PASS", out)
        self.assertEqual(3, out.count(self.digest("ora-pass-1")))
        self.assertEqual(3, out.count("(no existing secret)") // 2)

    def test_placeholder_jwt_key_is_not_mislabeled_as_invalid_format(self):
        external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV",
                                  "hpc.service.security.authenticationTokenSignatureKey": "${JWT_KEY}"})
        self.write_external(external)

        status, out, err = self.run_check()

        self.assertEqual(1, status)
        self.assertIn("hpc.service.security.authenticationTokenSignatureKey in {}: PLACEHOLDER"
                      .format(self.apps[0]), err)
        self.assertNotIn("INVALID-KEY", err)

    def test_pass_with_matching_secrets(self):
        self.put_secrets()
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertEqual(4, out.count(self.digest(JWT_KEY)))
        self.assertIn("version v-oracle", out)

    def test_pass_with_new_release_apps(self):
        self.put_secrets()
        self.apps = [self.write_app(name, NEW_BUNDLED) for name in ("api", "scheduler", "migration")]
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertIn("new release: reads the secret", out)

    def test_pass_with_explicit_pid(self):
        self.add_process("4243", ["java", "-Dcatalina.base=" + self.base], [])
        status, out, err = self.run_check("--pid", "4242")
        self.assertEqual(0, status, err)
        status, out, err = self.run_check("--pid", "999", prompts=())
        self.assertEqual(1, status)
        self.assertIn("Tomcat process 999 can't be read (FileNotFoundError)\n", err)

    def test_stop_when_pid_is_not_the_tomcat_of_the_base(self):
        self.add_process("4243", ["java", "-Dcatalina.base=/other/tomcat"], [])
        for pid in ("4243", "1"):
            with self.subTest(pid):
                status, out, err = self.run_check("--pid", pid, prompts=())
                self.assertEqual(1, status)
                self.assertIn("Process {} was not started with -Dcatalina.base={}: check --pid"
                              .format(pid, os.path.normpath(self.base)), err)

    def test_values_resolved_as_spring_does(self):
        # Escapes and continued lines resolve to the value the app loads.
        external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
        external["hpc.dao.oracle.password"] = "ora-\\\n    pass\\u002d1"
        self.write_external(external)
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertEqual(3, out.count(self.digest("ora-pass-1")))

    # Stop: values.

    def test_stop_on_secret_mismatch(self):
        self.put_secrets(LDAP={"password": "other-pass"})
        status, out, err = self.run_check()
        self.assertEqual(1, status)
        self.assertIn("hpc.integration.ldap.password differs between the apps or from DEV/LDAP", err)
        self.assertNotIn("other-pass", out + err)

    def test_stop_on_app_mismatch(self):
        # A key in the bundled file of one app only applies where the external file doesn't set it.
        external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
        del external["hpc.dao.oracle.username"]
        self.write_external(external)
        self.apps[0] = self.write_app("api", PREVIOUS_BUNDLED.replace("irods", "ora-user-1"))
        status, out, err = self.run_check()
        self.assertEqual(1, status)
        self.assertIn("hpc.dao.oracle.username differs", err)

    def test_stop_on_unusable_values(self):
        for value, label in (("", "EMPTY"), ("\\ \\ ", "BLANK"), ("< Configure Me >", "CONFIGURE-ME"),
                             ("${ORACLE_PASSWORD}", "PLACEHOLDER")):
            with self.subTest(label):
                # The external file wins, even when empty.
                self.write_external(dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV",
                                                    "hpc.dao.oracle.password": value}))
                status, out, err = self.run_check()
                self.assertEqual(1, status)
                self.assertIn("hpc.dao.oracle.password in {}: {}".format(self.apps[0], label), err)

    def test_stop_on_invalid_oracle_or_jwt_key_before_pass(self):
        for prop, invalid in (("hpc.dao.oracle.encryptor.key", "ORACLE_PRIVATE_INVALID_KEY"),
                              ("hpc.service.security.authenticationTokenSignatureKey",
                               "JWT_PRIVATE_INVALID_KEY")):
            with self.subTest(prop):
                external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
                external[prop] = invalid
                self.write_external(external)
                self.put_secrets()
                status, out, err = self.run_check()
                self.assertEqual(1, status)
                self.assertIn("{} in {}: INVALID-KEY".format(prop, self.apps[0]), err)
                self.assertNotIn(invalid, out + err)

    def test_stop_on_missing_value(self):
        external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
        del external["hpc.integration.ldap.password"]
        self.write_external(external)
        self.apps[0] = self.write_app("api", "hpc.service.systemAccount.aws.region=us-east-1\n")
        status, out, err = self.run_check()
        self.assertEqual(1, status)
        self.assertIn("hpc.integration.ldap.password in {}: MISSING".format(self.apps[0]), err)

    def test_stop_on_invalid_or_unreadable_secret(self):
        for state, reason in ((lambda: self.put_secret("DEV/JWT", {"key": "k", "username": "u"}),
                               "unexpected key"),
                              (lambda: self.update_state(fail={"get": "AccessDeniedException"}),
                               "AccessDeniedException")):
            with self.subTest(reason):
                self.set_state({})
                state()
                status, out, err = self.run_check()
                self.assertEqual(1, status)
                self.assertIn(reason, err)

    def test_stop_when_new_release_app_has_no_secret(self):
        self.apps[2] = self.write_app("migration", NEW_BUNDLED)
        status, out, err = self.run_check()
        self.assertEqual(1, status)
        self.assertIn("DEV/ORACLE doesn't exist, but an app is on the new release", err)

    # Stop: settings.

    def test_stop_on_prefix_or_region_mismatch(self):
        cases = (
            ({"hpc.integration.secrets.environmentPrefix": "UAT"}, PREVIOUS_BUNDLED,
             "hpc.integration.secrets.environmentPrefix = UAT, not DEV"),
            ({"hpc.service.systemAccount.aws.region": "us-west-2"}, PREVIOUS_BUNDLED,
             "hpc.service.systemAccount.aws.region = us-west-2, not us-east-1"),
            # Once set in the external file, the new release's key must match too.
            ({"hpc.integration.secrets.region": "us-west-2"}, PREVIOUS_BUNDLED,
             "hpc.integration.secrets.region = us-west-2, not us-east-1"),
            ({}, NEW_BUNDLED.replace("us-east-1", "us-west-2"),
             "hpc.integration.secrets.region = us-west-2, not us-east-1"),
        )
        for changes, bundled, message in cases:
            with self.subTest(message):
                external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
                external.update(changes)
                self.write_external(external)
                self.apps[0] = self.write_app("api", bundled)
                # Settings are checked before the rollout key is asked for.
                status, out, err = self.run_check(prompts=())
                self.assertEqual(1, status)
                self.assertIn(message, err)

    def test_require_region_key(self):
        # Without the flag, a previous-release app passes before the region key is added.
        status, out, err = self.run_check("--require-region-key", prompts=())
        self.assertEqual(1, status)
        self.assertIn("hpc.integration.secrets.region must be set in the external properties file", err)

        self.write_external(dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV",
                                            "hpc.integration.secrets.region": "us-east-1"}))
        status, out, err = self.run_check("--require-region-key")
        self.assertEqual(0, status, err)

        self.write_external(dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"}))
        self.apps[0] = self.write_app("api", NEW_BUNDLED)
        status, out, err = self.run_check("--require-region-key", prompts=())
        self.assertEqual(1, status)
        self.assertIn("hpc.integration.secrets.region must be set in the external properties file", err)

    def test_stop_on_missing_or_malformed_file(self):
        external = os.path.join(self.base, "conf", "hpc-server", "hpc-server.properties")
        os.remove(external)
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("hpc-server.properties can't be read (FileNotFoundError)", err)
        self.write(external, "a=\\u12\n")
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("is malformed", err)

    def test_stop_on_short_or_cancelled_rollout_key(self):
        status, out, err = self.run_check(prompts=("short",))
        self.assertEqual(1, status)
        self.assertIn("at least 32 characters", err)
        status, out, err = self.run_check(prompts=(KeyboardInterrupt(),))
        self.assertEqual(1, status)
        self.assertIn("cancelled", err)

    def test_rollout_key_file(self):
        self.put_secrets()
        key_file = self.write(os.path.join(self.work, "keys", "rollout.key"), ROLLOUT_KEY + "\n")
        os.chmod(key_file, 0o600)
        # Read from the file: no prompt.
        status, out, err = self.run_check("--rollout-key-file", key_file, prompts=())
        self.assertEqual(0, status, err)
        self.assertEqual(4, out.count(self.digest(VALUES["hpc.dao.oracle.password"])))

    def test_stop_on_unprotected_or_invalid_rollout_key_file(self):
        key_file = os.path.join(self.work, "keys", "rollout.key")
        link = os.path.join(self.work, "keys", "link.key")
        cases = (
            (ROLLOUT_KEY, 0o640, None, "has mode 640: allow access to its owner only (chmod 600)"),
            (ROLLOUT_KEY + "\n" + ROLLOUT_KEY, 0o600, None, "must hold the rollout key on one line"),
            ("", 0o600, None, "must hold the rollout key on one line"),
            ("short", 0o600, None, "at least 32 characters"),
            (ROLLOUT_KEY, 0o600, link, "link.key can't be read"),
            (None, None, os.path.join(self.work, "keys"), "keys is not a regular file"),
            (None, None, os.path.join(self.work, "missing.key"), "can't be read (FileNotFoundError)"),
        )
        for content, mode, path, message in cases:
            with self.subTest(message):
                if content is not None:
                    self.write(key_file, content)
                    os.chmod(key_file, mode)
                if path == link and not os.path.lexists(link):
                    os.symlink(key_file, link)
                status, out, err = self.run_check("--rollout-key-file", path or key_file, prompts=())
                self.assertEqual(1, status)
                self.assertIn(message, err)
                self.assertNotIn(ROLLOUT_KEY, out + err)
                self.assertEqual([], self.state().get("calls", []))

    def test_invalid_prefix(self):
        status, out, err = self.run_main(main, ["--catalina-base", self.base, "--prefix", "DE V",
                                                "--region", "us-east-1", "--api-properties", self.apps[0],
                                                "--scheduler-properties", self.apps[1],
                                                "--migration-properties", self.apps[2]],
                                         prompt=prompter(), proc_root=self.proc)
        self.assertEqual(2, status)
        self.assertIn("Invalid secret name", err)

    def test_stop_when_application_properties_files_are_not_distinct(self):
        duplicate_dir = os.path.join(self.work, "alternate-scheduler")
        os.mkdir(duplicate_dir)
        duplicate = os.path.join(duplicate_dir, "hpc-scheduler.properties")
        os.link(self.apps[0], duplicate)
        status, out, err = self.run_check("--scheduler-properties", duplicate, prompts=())
        self.assertEqual(1, status)
        self.assertIn("three distinct deployed properties files", err)

    # Stop: AWS identity.

    def test_aws_cli_runs_with_tomcat_environment(self):
        # The tool's own AWS_PROFILE and HOME differ from Tomcat's; the AWS CLI gets Tomcat's.
        self.patch_env("AWS_PROFILE", "tool-profile")
        self.patch_env("HOME", "/tool/home")
        self.put_secrets()
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base, "-Dother.aws.x=1"],
                         ["AWS_PROFILE=hpc", "HOME=/somewhere"])
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertIn("this tool runs as uid 1000/1000, Tomcat as uid 1000/1000", out)
        self.assertIn("the AWS CLI runs with Tomcat's environment", out)
        calls = self.state()["calls"]
        self.assertEqual(3, len(calls))
        self.assertEqual({"hpc"}, {call["AWS_PROFILE"] for call in calls})
        self.assertEqual({self.work}, {call["cwd"] for call in calls})
        self.assertNotIn("/somewhere", out + err)

    def test_aws_cli_uses_tomcat_working_directory(self):
        tomcat_cwd = os.path.join(self.work, "tomcat-cwd")
        os.mkdir(tomcat_cwd)
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base], [], cwd=tomcat_cwd)
        self.put_secrets()

        status, out, err = self.run_check()

        self.assertEqual(0, status, err)
        self.assertEqual({tomcat_cwd}, {call["cwd"] for call in self.state()["calls"]})

    def test_stop_when_aws_identity_may_differ(self):
        cases = (
            ((0, 0), [], [], "this tool runs as uid 0/0, not as Tomcat's uid 1000/1000"),
            ((0, TOMCAT_UID), [], [], "this tool runs as uid 0/1000, not as Tomcat's uid 1000/1000"),
            (None, ["-Daws.profile=x"], [], "command line -Daws.profile sets aws.profile"),
            (None, [], ["JAVA_TOOL_OPTIONS=-Duser.home=/x"], "JAVA_TOOL_OPTIONS -Duser.home sets user.home"),
            (None, [], ['JDK_JAVA_OPTIONS=-Xmx1g "-Daws.region=a value"'],
             "JDK_JAVA_OPTIONS -Daws.region sets aws.region"),
        )
        for uids, arguments, environ, message in cases:
            with self.subTest(message):
                self.uids = uids or (TOMCAT_UID, TOMCAT_UID)
                self.add_process("4242", ["java", "-Dcatalina.base=" + self.base] + arguments, environ)
                # Checked before the rollout key is asked for and any secret is read.
                status, out, err = self.run_check(prompts=())
                self.assertEqual(1, status)
                self.assertIn(message, err)
                self.assertNotIn("value", out + err)
                self.assertEqual([], self.state().get("calls", []))

    def test_property_names_only_from_option_starts(self):
        # A "-D" inside a value (quoted or not) is part of the value, not a property: it neither
        # stops nor is printed.
        for environ in (["JAVA_TOOL_OPTIONS=-Dother.x=prefix-Daws.PRIVATE_SUFFIX"],
                        ['JAVA_TOOL_OPTIONS=-Dother.p="a -Daws.PRIVATE_SUFFIX"'],
                        ["JDK_JAVA_OPTIONS='-Dother.p=b -Dhpc.dao.oracle.PRIVATE_SUFFIX'"]):
            with self.subTest(environ):
                self.add_process("4242", ["java", "-Dcatalina.base=" + self.base,
                                          "-Dother.y=-Daws.PRIVATE_SUFFIX"], environ)
                status, out, err = self.run_check()
                self.assertEqual(0, status, err)
                self.assertNotIn("PRIVATE_SUFFIX", out + err)

    def test_stop_on_unmatched_quote(self):
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base],
                         ['JAVA_TOOL_OPTIONS=-Dother.p="PRIVATE_SUFFIX'])
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("JAVA_TOOL_OPTIONS has an unmatched quote: check it by hand", err)
        self.assertNotIn("PRIVATE_SUFFIX", out + err)

    def test_stop_on_aws_property_in_catalina_properties(self):
        self.write(os.path.join(self.base, "conf", "catalina.properties"), "aws.accessKeyId=x\n")
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("catalina.properties sets aws.accessKeyId", err)

    # Stop: overrides.

    def test_stop_on_overrides(self):
        cases = (
            (["-Dhpc.dao.oracle.password=x"], [], "command line -Dhpc.dao.oracle.password"),
            ([], ["HPC_DAO_ORACLE_PASSWORD=x"], "environment variable HPC_DAO_ORACLE_PASSWORD"),
            ([], ["hpc.integration.secrets.region=x"], "environment variable hpc.integration.secrets.region"),
            ([], ['JAVA_TOOL_OPTIONS=-Xmx1g "-Dhpc.integration.ldap.password=a b"'],
             "JAVA_TOOL_OPTIONS -Dhpc.integration.ldap.password"),
            ([], ["JDK_JAVA_OPTIONS='-DHPC.SERVICE.SECURITY.AUTHENTICATIONTOKENSIGNATUREKEY=k'"],
             "JDK_JAVA_OPTIONS -DHPC.SERVICE.SECURITY.AUTHENTICATIONTOKENSIGNATUREKEY"),
            ([], ["_JAVA_OPTIONS=-Dhpc.service.systemAccount.aws.region=x"],
             "_JAVA_OPTIONS -Dhpc.service.systemAccount.aws.region"),
        )
        for arguments, environ, override in cases:
            with self.subTest(override):
                self.add_process("4242", ["java", "-Dcatalina.base=" + self.base] + arguments, environ)
                status, out, err = self.run_check(prompts=())
                self.assertEqual(1, status)
                self.assertIn("overridden by " + override, err)
                self.assertNotIn("a b", out + err)

    def test_stop_on_catalina_properties_override(self):
        home = os.path.join(self.work, "home")
        self.write(os.path.join(home, "conf", "catalina.properties"), "hpc.dao.oracle.username=x\n")
        self.write(os.path.join(self.base, "conf", "catalina.properties"), "shared.loader=\n")
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base, "-Dcatalina.home=" + home], [])
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("catalina.properties: hpc.dao.oracle.username", err)

    def test_unrelated_overrides_ignored(self):
        self.write(os.path.join(self.base, "conf", "catalina.properties"), "hpc.dao.oracle.url=x\n")
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base, "-Dhpc.dao.oracle.url=x",
                                  "-Dhpc.dao.oracle.passwordX=x"],
                         ["HPC_DAO_ORACLE_URL=x", "JAVA_TOOL_OPTIONS=-Dhpc.dao.oracle.maxActive=5"])
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertIn("0 override(s)", out)

    def test_stop_when_options_cannot_be_checked(self):
        for arguments, environ in ((["@/etc/tomcat/jvm.args"], []),
                                   ([], ["JAVA_TOOL_OPTIONS=-XX:VMOptionsFile=/etc/jvm"]),
                                   (["-Dcatalina.config=file:/etc/c.properties"], [])):
            with self.subTest(arguments or environ):
                self.add_process("4242", ["java", "-Dcatalina.base=" + self.base] + arguments, environ)
                status, out, err = self.run_check(prompts=())
                self.assertEqual(1, status)
                self.assertIn("check it by hand", err)

    def test_options_file_diagnostic_shows_no_option_text(self):
        # A value that mentions an options file stops (it can't be told apart safely) without
        # showing the option.
        environ = ['JAVA_TOOL_OPTIONS=-Dother.password="pa ss VMOptionsFile-word-part-value"']
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base], environ)
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("JAVA_TOOL_OPTIONS uses an options file", err)
        self.assertNotIn("word-part-value", out + err)

    def test_stop_before_echoed_rollout_key_input(self):
        def getpass_without_terminal(_):
            warnings.warn("Can not control echo on the terminal.", getpass.GetPassWarning)
            raise AssertionError("an echoed value was read")

        argv = ["--catalina-base", self.base, "--prefix", "DEV", "--region", "us-east-1"]
        argv += ["--api-properties", self.apps[0], "--scheduler-properties", self.apps[1],
                 "--migration-properties", self.apps[2]]
        status, out, err = self.run_main(main, argv, prompt=getpass_without_terminal, proc_root=self.proc,
                                         uids=self.uids)
        self.assertEqual(1, status)
        self.assertIn("Input can't be hidden here", err)
        self.assertNotIn("PASS", out)

    def test_surrogate_pair_value_matches_secret(self):
        external = dict(VALUES, **{"hpc.integration.secrets.environmentPrefix": "DEV"})
        external["hpc.dao.oracle.password"] = "ora\\uD83D\\uDD12"
        self.write_external(external)
        self.put_secrets(ORACLE={"password": "ora\U0001F512"})
        status, out, err = self.run_check()
        self.assertEqual(0, status, err)
        self.assertEqual(4, out.count(self.digest("ora\U0001F512")))

    def test_stop_when_tomcat_not_found_or_ambiguous(self):
        self.add_process("4242", ["java", "-Dcatalina.base=/other"], [])
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("0 Tomcat processes", err)
        self.add_process("4242", ["java", "-Dcatalina.base=" + self.base + "/"], [])
        self.add_process("4243", ["java", "-Dcatalina.base=" + self.base], [])
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("2 Tomcat processes", err)

    @unittest.skipIf(hasattr(os, "geteuid") and os.geteuid() == 0, "root reads any file")
    def test_stop_when_environment_unreadable(self):
        environ = os.path.join(self.proc, "4242", "environ")
        os.chmod(environ, 0)
        self.addCleanup(os.chmod, environ, stat.S_IRUSR | stat.S_IWUSR)
        status, out, err = self.run_check(prompts=())
        self.assertEqual(1, status)
        self.assertIn("Tomcat process 4242 can't be read (PermissionError): run as the Tomcat user", err)


if __name__ == "__main__":
    unittest.main()
