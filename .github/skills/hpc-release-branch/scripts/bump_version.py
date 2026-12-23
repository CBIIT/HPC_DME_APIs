#!/usr/bin/env python3
"""Set the HPC DME release version across POMs, CLI banner and utils/version.

Usage: bump_version.py NEW_VERSION [--repo PATH] [--check]

Only HPC-owned version fields are touched, so third-party dependencies that
happen to share the version string are never changed. Line endings (CRLF in
most POMs) are preserved.
"""
import argparse
import pathlib
import re
import subprocess
import sys

HPC_GAV = re.compile(
    r"(<groupId>\s*gov\.nih\.nci\.hpc\s*</groupId>\s*"
    r"<artifactId>\s*hpc(?:-[\w.-]+)?\s*</artifactId>\s*"
    r"<version>)\s*([^<$\s]+)\s*(</version>)"
)
API_VERSION = re.compile(r"(<api\.version>)\s*([^<$\s]+)\s*(</api\.version>)")
BANNER = re.compile(r'(public\s+String\s+getVersion\s*\(\s*\)\s*\{\s*return\s*")([^"]+)(";)')
UTILS_VERSION = re.compile(r"^(hpc\.jar\.version=hpc-cli-)(.+?)(\.jar)[ \t]*$", re.M)

BANNER_PATH = "src/hpc-cli/src/main/java/gov/nih/nci/hpc/cli/commands/HpcBannerProvider.java"


def target_poms(repo):
    poms = [repo / "src/pom.xml", repo / "src/hpc-cli/pom.xml", repo / "src/hpc-web/pom.xml"]
    poms += sorted((repo / "src/hpc-server").glob("**/pom.xml"))
    return [p for p in poms if p.exists() and "/target/" not in p.as_posix()]


def apply(path, pattern, new, changes, repo, check, count_expected=None):
    with open(path, encoding="utf-8", newline="") as fh:
        text = fh.read()
    found = []

    def repl(m):
        found.append(m.group(2))
        return f"{m.group(1)}{new}{m.group(3)}"

    updated = pattern.sub(repl, text)
    rel = path.relative_to(repo).as_posix()
    if count_expected is not None and len(found) != count_expected:
        sys.exit(f"ERROR: expected {count_expected} match(es) in {rel}, found {len(found)}")
    for old in found:
        if old != new:
            changes.append((rel, old, new))
    if updated != text and not check:
        with open(path, "w", encoding="utf-8", newline="") as fh:
            fh.write(updated)
    return found


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("version")
    ap.add_argument("--repo", default=None)
    ap.add_argument("--check", action="store_true", help="report changes without writing")
    args = ap.parse_args()

    if not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
        sys.exit(f"ERROR: version must look like X.Y.Z, got {args.version!r}")

    repo = pathlib.Path(
        args.repo
        or subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip()
    )
    if not (repo / "src/pom.xml").exists():
        sys.exit(f"ERROR: {repo} does not look like the HPC_DME_APIs repo")

    with open(repo / "src/pom.xml", encoding="utf-8", newline="") as fh:
        m = HPC_GAV.search(fh.read())
    old_version = m.group(2) if m else None

    changes = []
    for pom in target_poms(repo):
        found = apply(pom, HPC_GAV, args.version, changes, repo, args.check)
        if not found:
            sys.exit(f"ERROR: no HPC version found in {pom.relative_to(repo)}")
        if pom.as_posix().endswith("src/hpc-web/pom.xml"):
            apply(pom, API_VERSION, args.version, changes, repo, args.check, count_expected=1)

    apply(repo / BANNER_PATH, BANNER, args.version, changes, repo, args.check, count_expected=1)
    apply(repo / "utils/version", UTILS_VERSION, args.version, changes, repo, args.check, count_expected=1)

    mode = "Would change" if args.check else "Changed"
    print(f"Current src/pom.xml version: {old_version} -> target {args.version}")
    print(f"{mode} {len(changes)} version field(s):")
    for rel, old, new in changes:
        print(f"  {rel}: {old} -> {new}")

    if not args.check and old_version and old_version != args.version:
        leftovers = subprocess.run(
            ["git", "-C", str(repo), "grep", "-nF", old_version, "--",
             "src/pom.xml", "src/hpc-server", "src/hpc-cli", "src/hpc-web/pom.xml", "utils/version",
             ":!*.md", ":!*.txt"],
            capture_output=True, text=True,
        ).stdout.strip()
        if leftovers:
            print(f"\nNOTE: '{old_version}' still appears here (review; may be unrelated):\n{leftovers}")


if __name__ == "__main__":
    main()
