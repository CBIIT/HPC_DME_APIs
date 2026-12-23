"""Tests of hpc_java_properties: each case is also checked against java.util.Properties when a JDK
(11+) is available, so the parser can't drift from what Spring sees."""

import os
import shutil
import subprocess
import tempfile
import unittest

import support
import hpc_java_properties

# Java program that prints each property as "<hex key> <hex value>" (UTF-16 code units).
JAVA_LOADER = """
import java.io.FileInputStream;
import java.util.Properties;
import java.util.TreeSet;

public class LoadProperties {
    public static void main(String[] args) throws Exception {
        Properties properties = new Properties();
        try (FileInputStream in = new FileInputStream(args[0])) {
            properties.load(in);
        }
        for (String key : new TreeSet<>(properties.stringPropertyNames())) {
            System.out.println(hex(key) + " " + hex(properties.getProperty(key)));
        }
    }

    static String hex(String text) {
        StringBuilder builder = new StringBuilder();
        for (char c : text.toCharArray()) {
            builder.append(String.format("%04x", (int) c));
        }
        return builder.toString();
    }
}
"""

CASES = [
    ("plain", b"a=1\nb = 2\nc:3\nd 4\n", {"a": "1", "b": "2", "c": "3", "d": "4"}),
    ("empty and blank values", b"a=\nb=   \nc\n", {"a": "", "b": "", "c": ""}),
    ("trailing whitespace kept", b"a=x  \n", {"a": "x  "}),
    ("comments", b"# a=1\n! b=2\n  # c=3\nd=4 # not a comment\n",
     {"d": "4 # not a comment"}),
    ("line endings", b"a=1\r\nb=2\rc=3\n", {"a": "1", "b": "2", "c": "3"}),
    ("continuation", b"a=one \\\n    two\\\n three\n", {"a": "one twothree"}),
    ("continuation ended by empty line", b"a=one\\\n\nb=2\n", {"a": "one", "b": "2"}),
    ("continuation then comment-like line", b"a=one\\\n# two\n", {"a": "one# two"}),
    ("even backslashes end the line", b"a=one\\\\\nb=2\n", {"a": "one\\", "b": "2"}),
    ("backslash at end of file", b"a=one\\", {"a": "one"}),
    ("lone backslash line then comment", b"\\\n# comment \\\nhpc.dao.oracle.password=x\n",
     {"hpc.dao.oracle.password": "x"}),
    ("lone backslash line then blank line and comment", b"  \\\n\n! c\na=1\n", {"a": "1"}),
    ("continuation through lone backslash line", b"a=1\\\n\\\n# c \\\nb=x\nd=2\n",
     {"a": "1# c b=x", "d": "2"}),
    ("escaped separators in key", b"a\\=b\\:c\\ d=1\n", {"a=b:c d": "1"}),
    ("separator then whitespace and second separator", b"a = = 1\nb :x\n", {"a": "= 1", "b": "x"}),
    ("escapes", b"a=\\t\\n\\r\\f\\q\\\\\n", {"a": "\t\n\r\fq\\"}),
    ("unicode escape", b"a=\\u00e9\\u0041\n", {"a": "\u00e9A"}),
    ("iso-8859-1 bytes", b"a=\xe9\n", {"a": "\u00e9"}),
    ("duplicates: last wins", b"a=1\na=2\n", {"a": "2"}),
    ("leading form feed and tab", b"\f\ta=1\n", {"a": "1"}),
    ("configure me placeholder", b"a=< Configure Me >\n", {"a": "< Configure Me >"}),
    ("surrogate pair escape is one character", b"a=\\uD83D\\uDD12x\n", {"a": "\U0001F512x"}),
    ("lone surrogate escape kept", b"a=\\uD83Dx\n", {"a": "\ud83dx"}),
]


def _java():
    """Return the path of a java launcher (JAVA_HOME first), or None."""
    home = os.environ.get("JAVA_HOME")
    if home and os.path.exists(os.path.join(home, "bin", "java")):
        return os.path.join(home, "bin", "java")
    return shutil.which("java")


class JavaPropertiesTest(unittest.TestCase):

    def setUp(self):
        os.makedirs(support.TARGET_DIR, exist_ok=True)
        self.work = tempfile.mkdtemp(prefix="hpc-properties-test-", dir=support.TARGET_DIR)
        self.addCleanup(shutil.rmtree, self.work, True)

    def write(self, name, data):
        path = os.path.join(self.work, name)
        with open(path, "wb") as f:
            f.write(data)
        return path

    def test_cases(self):
        for name, data, expected in CASES:
            with self.subTest(name):
                self.assertEqual(expected, hpc_java_properties.load(self.write("case.properties", data)))

    def test_malformed_unicode_escape(self):
        for data in (b"a=\\u12\n", b"a=\\u12zz\n"):
            with self.subTest(data):
                with self.assertRaises(hpc_java_properties.PropertiesError):
                    hpc_java_properties.load(self.write("bad.properties", data))

    def test_missing_file(self):
        with self.assertRaises(OSError):
            hpc_java_properties.load(os.path.join(self.work, "missing.properties"))

    def test_cases_match_java(self):
        java = _java()
        if not java:
            self.skipTest("no java launcher")
        source = self.write("LoadProperties.java", JAVA_LOADER.encode("ascii"))
        for name, data, expected in CASES:
            with self.subTest(name):
                path = self.write("case.properties", data)
                completed = subprocess.run([java, source, path], stdout=subprocess.PIPE,
                                           stderr=subprocess.PIPE, universal_newlines=True)
                if completed.returncode != 0 and "LoadProperties.java" in completed.stderr:
                    self.skipTest("java can't run source files (needs JDK 11+)")
                self.assertEqual(0, completed.returncode, completed.stderr)
                loaded = {}
                for line in completed.stdout.splitlines():
                    key, _, value = line.partition(" ")
                    loaded[_unhex(key)] = _unhex(value)
                self.assertEqual(expected, loaded)


def _unhex(text):
    """Decode the Java program's hex UTF-16 code units (a surrogate pair is one character)."""
    return bytes.fromhex(text).decode("utf-16-be", "surrogatepass")


if __name__ == "__main__":
    unittest.main()
