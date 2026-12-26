#!/usr/bin/env bash
# Succeeds if a change touches nothing but documents, which GitHub doesn't test: paths-ignore in
# .github/workflows/e2e.yml has the same list, so change both together.
#
#   scripts/docs-only.sh <from> <to>    e.g. HEAD^1 HEAD, or origin/master...HEAD for a whole branch
set -euo pipefail
cd "$(dirname "$0")/.."
# --no-renames also lists the old path of a file that was moved.
changed=$(git -c core.quotePath=false diff --name-only --no-renames "$@")
[ -n "$changed" ] && ! grep -qvE '\.md$|^docs/|(^|/)LICENSE$' <<<"$changed"
