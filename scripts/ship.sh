#!/usr/bin/env bash
# Ship the current branch: check, push, open a PR against the default branch, squash-merge it.
#
#   scripts/ship.sh "Title" ["Body"]    commit your work first; run from a feature branch
#   scripts/ship.sh --no-check "Title"  skip scripts/check.sh (when it just ran)
#   scripts/ship.sh --no-merge "Title"  stop after opening the PR
#
# Does not release: for an app release afterwards use scripts/release.sh --publish [--ci].
set -euo pipefail
cd "$(dirname "$0")/.."

check=1 merge=1 args=()
for a in "$@"; do
    case "$a" in
        --no-check) check=0 ;;
        --no-merge) merge=0 ;;
        *) args+=("$a") ;;
    esac
done
title="${args[0]:-}" body="${args[1]:-}"
[ -n "$title" ] || { echo "usage: scripts/ship.sh [--no-check] [--no-merge] \"Title\" [\"Body\"]" >&2; exit 2; }

base=$(gh repo view --json defaultBranchRef -q .defaultBranchRef.name)
branch=$(git rev-parse --abbrev-ref HEAD)
[ "$branch" != "$base" ] || { echo "on $base: switch to a feature branch first" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes: commit first" >&2; exit 1; }

if [ "$check" = 1 ]; then scripts/check.sh || { echo "check.sh failed; not shipping" >&2; exit 1; }; fi

git push -q -u origin "$branch"
if ! url=$(gh pr view "$branch" --json url -q .url 2>/dev/null); then
    url=$(gh pr create --base "$base" --head "$branch" --title "$title" --body "${body:-$title}")
fi
echo "PR: $url"
if [ "$merge" = 1 ]; then
    gh pr merge "$url" --squash --delete-branch
    echo "merged into $base"
fi
