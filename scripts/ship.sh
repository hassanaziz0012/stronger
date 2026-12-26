#!/usr/bin/env bash
# Ship the current branch: check, push, open a PR against the default branch, wait for GitHub's
# checks (unit, end-to-end and cloud tests, about 5 minutes), squash-merge it.
#
#   scripts/ship.sh "Title" ["Body"]    commit your work first; run from a feature branch
#   scripts/ship.sh --no-check "Title"  skip scripts/check.sh (when it just ran)
#   scripts/ship.sh --no-merge "Title"  stop after opening the PR
#   scripts/ship.sh --no-wait "Title"   merge without waiting for GitHub's checks
#
# A branch that changes only documents (scripts/docs-only.sh) is merged right away: nothing tests those.
#
# Talks to GitHub through its REST API only (gh api): Claude cloud sessions block GraphQL, which
# gh pr and gh repo use.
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

# owner/name from the remote's address, whatever its form (https, ssh, a cloud session's proxy).
repo=$(git remote get-url origin | sed -E 's#/*$##; s#\.git$##; s#^.*[/:]([^/:]+/[^/]+)$#\1#')
owner=${repo%%/*}
base=$(gh api "repos/$repo" --jq .default_branch)
branch=$(git rev-parse --abbrev-ref HEAD)
[ "$branch" != "$base" ] || { echo "on $base: switch to a feature branch first" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes: commit first" >&2; exit 1; }

git fetch -q origin "+refs/heads/$base:refs/remotes/origin/$base"
if scripts/docs-only.sh "origin/$base...HEAD"; then
    echo "only documents changed: no checks to run"
    check=0 wait=0
fi

if [ "$check" = 1 ]; then scripts/check.sh || { echo "check.sh failed; not shipping" >&2; exit 1; }; fi

git push -q -u origin "$branch"
# Open pull requests only: a reused branch name must not pick up a merged one.
pr=$(gh api -X GET "repos/$repo/pulls" -f state=open -f head="$owner:$branch" -f base="$base" --jq '.[0].number // empty')
[ -n "$pr" ] || pr=$(gh api "repos/$repo/pulls" -f base="$base" -f head="$branch" -f title="$title" -f body="${body:-$title}" --jq .number)
echo "PR: https://github.com/$repo/pull/$pr"
[ "$merge" = 1 ] || exit 0

sha=$(git rev-parse HEAD)
if [ "$wait" = 1 ]; then
    # The run for the pushed commit takes a moment to appear.
    run=""
    for _ in $(seq 1 30); do
        run=$(gh api "repos/$repo/actions/workflows/e2e.yml/runs?head_sha=$sha&event=pull_request&per_page=1" --jq '.workflow_runs[0].id // empty')
        [ -n "$run" ] && break
        sleep 4
    done
    [ -n "$run" ] || { echo "no E2E run started for $sha; not merging (conflicts with $base?)" >&2; exit 1; }
    echo "waiting for the checks: https://github.com/$repo/actions/runs/$run"
    failures=0
    while :; do
        # One failed request must not end the wait; ten in a row do.
        if state=$(gh api "repos/$repo/actions/runs/$run" --jq '.status + " " + (.conclusion // "")'); then
            failures=0
            case "$state" in
                "completed success") break ;;
                completed*) echo "checks failed (${state#completed }); not merging. See: gh run view $run --log-failed" >&2; exit 1 ;;
            esac
        else
            failures=$((failures + 1))
            [ "$failures" -lt 10 ] || { echo "can't reach GitHub to follow run $run; not merging" >&2; exit 1; }
        fi
        sleep 10
    done
fi
# sha: refuse if someone pushed to the branch after the checks.
gh api -X PUT "repos/$repo/pulls/$pr/merge" -f merge_method=squash -f sha="$sha" --jq .message
echo "merged into $base"

# Tidying up; the merge is done whatever happens here. A cloud session may not be allowed to delete the branch.
gh api -X DELETE "repos/$repo/git/refs/heads/$branch" >/dev/null 2>&1 || echo "note: couldn't delete $branch on GitHub"
if git fetch -q origin "+refs/heads/$base:refs/remotes/origin/$base" && git switch -q "$base" 2>/dev/null; then
    git merge -q --ff-only "origin/$base" || echo "note: local $base has commits of its own; not updated"
    # -D: a squash merge leaves the branch looking unmerged. Only while it holds nothing but what was merged.
    if [ "$(git rev-parse "refs/heads/$branch")" = "$sha" ]; then
        git branch -q -D "$branch"
    else
        echo "note: kept $branch: it has commits made after the push that was merged"
    fi
fi
