#!/usr/bin/env bash
# Build HPC DME at the version in src/pom.xml and refresh utils/hpc-client jars.
#
# Usage: build_and_refresh_jars.sh [--online] [--skip-web]
#   --online    allow Maven to reach remote repos (default: offline, -o)
#   --skip-web  don't build hpc-web
#
# Steps: install root parent POM -> install hpc-server -> install hpc-cli (its
# install phase copies jars into utils/hpc-client) -> package hpc-web ->
# make utils/hpc-client match the fresh build (remove stale/old-version jars) ->
# verify the CLI manifest classpath -> stage utils/.
set -euo pipefail

MVN_OFFLINE="-o"
BUILD_WEB=1
for arg in "$@"; do
  case "$arg" in
    --online) MVN_OFFLINE="" ;;
    --skip-web) BUILD_WEB=0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

REPO=$(git rev-parse --show-toplevel)
cd "$REPO"
VERSION=$(python3 - <<'EOF'
import re
t = open("src/pom.xml", encoding="utf-8").read()
print(re.search(r"<artifactId>\s*hpc\s*</artifactId>\s*<version>\s*([^<\s]+)", t).group(1))
EOF
)
echo "==> Building HPC DME $VERSION"

java_major=$(java -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+).*/\1/')
if [ "$java_major" != "21" ]; then
  echo "ERROR: JDK 21 required (found $java_major)" >&2; exit 1
fi

mvn_run() { # $1 = dir, rest = goals/flags
  local dir=$1; shift
  echo "==> mvn $* ($dir)"
  (cd "$dir" && mvn -q $MVN_OFFLINE -DskipTests "$@")
}

FRONTEND=src/hpc-web/hpc-web-frontend
preexisting=()
for d in .next node_modules out; do
  [ -e "$FRONTEND/$d" ] && preexisting+=("$d")
done

mvn_run src -N install
mvn_run src/hpc-server clean install
mvn_run src/hpc-cli clean install
if [ "$BUILD_WEB" = 1 ]; then
  mvn_run src/hpc-web clean package
  # The web build leaves untracked, un-ignored frontend output; remove only what it created.
  for d in .next node_modules out; do
    if [[ ! " ${preexisting[*]-} " =~ " $d " ]] && [ -e "$FRONTEND/$d" ] \
       && [ -z "$(git ls-files -- "$FRONTEND/$d" | head -1)" ]; then
      rm -rf "${FRONTEND:?}/$d"
    fi
  done
fi

echo "==> Syncing utils/hpc-client with the build"
CLI_TARGET=src/hpc-cli/target
CLIENT=utils/hpc-client
[ -f "$CLI_TARGET/hpc-cli-$VERSION.jar" ] || { echo "ERROR: $CLI_TARGET/hpc-cli-$VERSION.jar missing" >&2; exit 1; }

for jar in "$CLIENT"/hpc-cli-*.jar; do
  [ "$(basename "$jar")" = "hpc-cli-$VERSION.jar" ] && continue
  echo "    remove $jar"; git rm -q -f --ignore-unmatch -- "$jar"; rm -f -- "$jar"
done
for jar in "$CLIENT"/lib/*.jar; do
  name=$(basename "$jar")
  if [ ! -f "$CLI_TARGET/lib/$name" ]; then
    echo "    remove $jar (not produced by build)"; git rm -q -f --ignore-unmatch -- "$jar"; rm -f -- "$jar"
  fi
done

echo "==> Verifying CLI manifest classpath"
# Read the manifest first, so a missing jar, an unreadable manifest or no Class-Path stops the script
# (a failure inside a process substitution would go unnoticed and leave nothing to verify).
classpath=$(unzip -p "$CLIENT/hpc-cli-$VERSION.jar" META-INF/MANIFEST.MF | tr -d '\r' \
          | perl -0pe 's/\n //g' | sed -n 's/^Class-Path: //p') \
  || { echo "ERROR: can't read the manifest of $CLIENT/hpc-cli-$VERSION.jar" >&2; exit 1; }
[ -n "$classpath" ] || { echo "ERROR: no Class-Path in the manifest of $CLIENT/hpc-cli-$VERSION.jar" >&2; exit 1; }
missing=0
for j in $classpath; do
  [ -f "$CLIENT/$j" ] || { echo "    MISSING $CLIENT/$j"; missing=1; }
done
[ "$missing" = 0 ] || { echo "ERROR: CLI classpath incomplete" >&2; exit 1; }

grep -q "hpc-cli-$VERSION.jar" utils/version || echo "WARNING: utils/version does not reference hpc-cli-$VERSION.jar"

git add -A -- utils/hpc-client utils/version
echo "==> Artifacts:"
ls src/hpc-server/hpc-ws-rs-impl/target/*-"$VERSION".war src/hpc-server/hpc-scheduler/target/*-"$VERSION".war \
   "$CLI_TARGET"/hpc-cli-"$VERSION".jar 2>/dev/null
[ "$BUILD_WEB" = 1 ] && ls src/hpc-web/target/hpc-web-"$VERSION".war
echo "==> utils changes (staged):"
git --no-pager diff --cached --name-status -- utils
