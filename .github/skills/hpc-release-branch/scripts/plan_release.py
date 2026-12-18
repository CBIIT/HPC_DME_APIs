#!/usr/bin/env python3
"""Gather facts and compute the version for an HPC DME release branch (read-only).

Usage:
  plan_release.py (--type major|minor | --version X.Y.Z) [--base origin/master] [--no-fetch]

Version rules (from the base branch's src/pom.xml version X.Y.Z):
  major -> X.(Y+1).0     e.g. 3.33.0 -> 3.34.0
  minor -> X.Y.(Z+1)     e.g. 3.33.0 -> 3.33.1

Makes no changes besides `git fetch`.
"""
import argparse
import os
import re
import subprocess
import sys

sys.dont_write_bytecode = True  # a __pycache__ dir would make the tree look dirty
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bump_version import API_VERSION, BANNER, BANNER_PATH, HPC_GAV, UTILS_VERSION  # noqa: E402


def git(*args, check=True):
    r = subprocess.run(["git", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        sys.exit(f"ERROR: git {' '.join(args)}: {r.stderr.strip()}")
    return r.stdout.strip()


def show(ref, path):
    return git("show", f"{ref}:{path}", check=False)


def first(pattern, text):
    m = pattern.search(text or "")
    return m.group(2) if m else "(not found)"


def vkey(v):
    return tuple(int(x) for x in v.split("."))


def main():
    ap = argparse.ArgumentParser()
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--type", choices=["major", "minor"])
    g.add_argument("--version")
    ap.add_argument("--base", default="origin/master")
    ap.add_argument("--no-fetch", action="store_true")
    args = ap.parse_args()

    os.chdir(git("rev-parse", "--show-toplevel"))
    if not args.no_fetch:
        git("fetch", "-q", "--prune", "origin")

    base_sha = git("rev-parse", "--short", args.base)
    base_subject = git("log", "-1", "--format=%s (%cr)", args.base)
    base_version = first(HPC_GAV, show(args.base, "src/pom.xml"))
    if not re.fullmatch(r"\d+\.\d+\.\d+", base_version):
        sys.exit(f"ERROR: could not read version from {args.base}:src/pom.xml")

    x, y, z = vkey(base_version)
    if args.type == "major":
        new = f"{x}.{y + 1}.0"
    elif args.type == "minor":
        new = f"{x}.{y}.{z + 1}"
    else:
        if not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
            sys.exit(f"ERROR: version must look like X.Y.Z, got {args.version!r}")
        new = args.version
    branch = f"releases/{new}"

    remote_releases = sorted(
        {b.split("releases/", 1)[1] for b in git("branch", "-r", "--list", "origin/releases/*").split()
         if re.fullmatch(r"origin/releases/\d+\.\d+\.\d+", b)},
        key=vkey,
    )
    local_releases = {b.split("releases/", 1)[1]
                      for b in git("branch", "--list", "--format=%(refname:short)", "releases/*").split()
                      if re.fullmatch(r"releases/\d+\.\d+\.\d+", b)}
    exists_local = new in local_releases
    exists_remote = new in remote_releases
    taken = set(remote_releases) | local_releases
    suggestion = None
    if exists_local or exists_remote:
        nx, ny, nz = vkey(new)
        while f"{nx}.{ny}.{nz}" in taken:
            if args.type == "major":
                ny += 1
            else:
                nz += 1
        suggestion = f"{nx}.{ny}.{nz}"

    web_pom = show(args.base, "src/hpc-web/pom.xml")
    web_own = re.search(r"<artifactId>\s*hpc-web\s*</artifactId>\s*<version>\s*([^<\s]+)", web_pom or "")
    jars = [p for p in git("ls-tree", "-r", "--name-only", args.base, "--", "utils/hpc-client").splitlines()
            if re.search(r"/(hpc-cli|lib/hpc-[a-z-]+)-\d+\.\d+\.\d+\.jar$", p)]

    status = git("status", "--porcelain", "--untracked-files=all")
    merging = os.path.exists(git("rev-parse", "--git-path", "MERGE_HEAD"))
    java = subprocess.run(["java", "-version"], capture_output=True, text=True).stderr.splitlines()
    java = java[0] if java else "(java not found)"

    print("## Release plan facts")
    print(f"base:              {args.base} @ {base_sha} - {base_subject}")
    print(f"base version:      {base_version} (src/pom.xml)")
    print(f"bump:              {args.type or 'explicit'} -> {new}")
    print(f"new branch:        {branch}")
    print(f"branch exists:     local={exists_local} remote={exists_remote}")
    if suggestion:
        print(f"CONFLICT:          {branch} already exists; next free {args.type or 'patch'} version is {suggestion}")
    print(f"latest releases:   {', '.join(remote_releases[-5:]) or '(none)'}")
    print(f"current branch:    {git('rev-parse', '--abbrev-ref', 'HEAD')}")
    print(f"working tree:      {'CLEAN' if not status else 'DIRTY'}{' (MERGE IN PROGRESS)' if merging else ''}")
    if status:
        print("  " + status.replace("\n", "\n  "))
    java_warn = "" if '"21' in java else "  <-- JDK 21 REQUIRED"
    print(f"java:              {java}{java_warn}")
    print()
    print("## Version fields at base (all will become " + new + ")")
    print(f"src/pom.xml version:        {base_version}")
    print(f"hpc-web own <version>:      {web_own.group(1) if web_own else '(not found)'}")
    print(f"hpc-web <api.version>:      {first(API_VERSION, web_pom)}")
    print(f"CLI banner getVersion():    {first(BANNER, show(args.base, BANNER_PATH))}")
    print(f"utils/version hpc-cli jar:  {first(UTILS_VERSION, show(args.base, 'utils/version'))}")
    print("utils/hpc-client HPC jars (will be replaced):")
    for j in jars:
        print(f"  {j}")


if __name__ == "__main__":
    main()
