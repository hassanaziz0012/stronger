#!/usr/bin/env bash
# Ship the current branch: check, push, open a PR against the default branch, wait for GitHub's
# checks (unit, end-to-end and cloud tests, about 15-20 minutes), squash-merge it.
#
#   scripts/ship.sh "Title" ["Body"]    commit your work first; run from a feature branch
#   scripts/ship.sh --no-check "Title"  skip scripts/check.sh (when it just ran)
#   scripts/ship.sh --no-merge "Title"  stop after opening the PR
#   scripts/ship.sh --no-wait "Title"   merge without waiting for GitHub's checks (docs-only changes)
#
# Does not release: for an app release afterwards use scripts/release.sh --publish [--ci].
set -euo pipefail
cd "$(dirname "$0")/.."

check=1 merge=1 wait=1 args=()
for a in "$@"; do
    case "$a" in
        --no-check) check=0 ;;
        --no-merge) merge=0 ;;
        --no-wait) wait=0 ;;
        *) args+=("$a") ;;
    esac
done
title="${args[0]:-}" body="${args[1]:-}"
[ -n "$title" ] || { echo "usage: scripts/ship.sh [--no-check] [--no-merge] [--no-wait] \"Title\" [\"Body\"]" >&2; exit 2; }

base=$(gh repo view --json defaultBranchRef -q .defaultBranchRef.name)
branch=$(git rev-parse --abbrev-ref HEAD)
[ "$branch" != "$base" ] || { echo "on $base: switch to a feature branch first" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes: commit first" >&2; exit 1; }

if [ "$check" = 1 ]; then scripts/check.sh || { echo "check.sh failed; not shipping" >&2; exit 1; }; fi

git push -q -u origin "$branch"
# Open pull requests only: a reused branch name must not pick up a merged one.
url=$(gh pr list --head "$branch" --state open --json url -q '.[0].url // empty')
[ -n "$url" ] || url=$(gh pr create --base "$base" --head "$branch" --title "$title" --body "${body:-$title}")
echo "PR: $url"
if [ "$merge" = 1 ]; then
    if [ "$wait" = 1 ]; then
        # The run for the pushed commit takes a moment to appear.
        sha=$(git rev-parse HEAD) run=""
        for _ in $(seq 1 30); do
            run=$(gh run list --workflow e2e.yml --commit "$sha" --event pull_request --limit 1 --json databaseId -q '.[0].databaseId // empty')
            [ -n "$run" ] && break
            sleep 4
        done
        [ -n "$run" ] || { echo "no E2E run started for $sha; not merging (conflicts with $base?)" >&2; exit 1; }
        echo "waiting for the checks: $(gh run view "$run" --json url -q .url)"
        gh run watch "$run" --exit-status --interval 30 >/dev/null || { echo "checks failed; not merging. See: gh run view $run --log-failed" >&2; exit 1; }
    fi
    gh pr merge "$url" --squash --delete-branch
    echo "merged into $base"
fi
