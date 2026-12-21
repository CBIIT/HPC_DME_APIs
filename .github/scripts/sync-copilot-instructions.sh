#!/usr/bin/env bash
# Mirrors each project's src/<project>/.github/copilot-instructions.md to
# .github/instructions/<project>.instructions.md (applyTo: src/<project>/**).
#
# GitHub Copilot code review and the cloud agent read only the repository root .github, so the
# per-project files (used by IDEs that open a single src/<project>) are invisible to them without
# these copies. Edit the per-project file, then run this script and commit both.
#
# Usage: .github/scripts/sync-copilot-instructions.sh [--check]
#   --check  exit 1 (and list the files) if a copy is missing, out of date or orphaned; change nothing.
set -euo pipefail

root="$(git rev-parse --show-toplevel)"
cd "$root"

check=false
case "${1:-}" in
  --check) check=true ;;
  "") ;;
  *) echo "Usage: $0 [--check]" >&2; exit 2 ;;
esac

stale=0
shopt -s nullglob
sources=(src/*/.github/copilot-instructions.md)
[ ${#sources[@]} -gt 0 ] || { echo "No src/*/.github/copilot-instructions.md found" >&2; exit 1; }

$check || mkdir -p .github/instructions
for src in "${sources[@]}"; do
  project="${src#src/}"
  project="${project%%/*}"
  dest=".github/instructions/${project}.instructions.md"
  expected="$(
    printf -- '---\napplyTo: "src/%s/**"\n---\n\n' "$project"
    printf -- '<!-- Generated from %s by .github/scripts/sync-copilot-instructions.sh. Do not edit;\n' "$src"
    printf -- '     edit the source and rerun the script. Relative paths below are relative to src/%s/. -->\n\n' "$project"
    cat "$src"
  )"
  if [ -f "$dest" ] && [ "$(cat "$dest")" == "$expected" ]; then
    continue
  fi
  if $check; then
    echo "Out of date: $dest (run .github/scripts/sync-copilot-instructions.sh)"
    stale=1
  else
    printf '%s\n' "$expected" > "$dest"
    echo "Updated $dest"
  fi
done

for dest in .github/instructions/*.instructions.md; do
  grep -q '^<!-- Generated from src/' "$dest" || continue
  project="$(basename "$dest" .instructions.md)"
  if [ ! -f "src/$project/.github/copilot-instructions.md" ]; then
    if $check; then
      echo "Orphaned: $dest (src/$project/.github/copilot-instructions.md no longer exists)"
      stale=1
    else
      rm "$dest"
      echo "Removed $dest"
    fi
  fi
done

exit "$stale"
