#!/usr/bin/env bash
# For e2e.yml: what doesn't have to run, as GitHub outputs.
#   tested=true    a push to master (or a release on top of it) has exactly the files its pull request
#                  already passed with: nothing has to run
#   no_phone=true  nothing changed that goes into the app or its phone tests
#   tests=09 20 25 of those, only the server changed (cloud/worker, cloud/migrations): the phone tests that
#                  run the real Worker are enough
# When in doubt (an API error, a direct push, a branch that was behind) it prints neither, and everything
# runs. Every job that can be skipped asks for itself, rather than wait for another job to say it.
# Needs GH_TOKEN, BEFORE (the branch's commit before the push), FULL=true to run everything regardless,
# and a checkout with the parent commit.
set -eo pipefail
cd "$(dirname "$0")/.."

say() { echo "$*" >&2; [ -z "${GITHUB_STEP_SUMMARY:-}" ] || echo "$*" >> "$GITHUB_STEP_SUMMARY"; }

# The jobs that ask must get the same answer, so one failed request mustn't change it.
api() {
  local out wait
  for wait in 0 3 10; do sleep "$wait"; out=$(gh api "$@") && { printf '%s\n' "$out"; return; }; done
  return 1
}

[ "${FULL:-}" = true ] && exit 0
if [ "$GITHUB_EVENT_NAME" = push ]; then
  commit=$(git rev-parse HEAD)
  # release.sh's commit changes only the version and the changelog: go by the one before it.
  if git rev-parse -q --verify HEAD^1 >/dev/null &&
    [ "$(git diff --name-only HEAD^1 HEAD | LC_ALL=C sort | tr '\n' ' ')" = "CHANGELOG.md app/build.gradle.kts " ] &&
    ! git diff -U0 HEAD^1 HEAD -- app/build.gradle.kts | grep -E '^[-+] ' | grep -qvE '^[-+] *version(Code = [0-9]+|Name = "[0-9.]+")$'; then
    commit=$(git rev-parse HEAD^1)
  fi
  tree=$(git rev-parse "$commit^{tree}")
  for head in $(api "repos/$GITHUB_REPOSITORY/commits/$commit/pulls" --jq '.[] | select(.merged_at != null) | .head.sha' || true); do
    [ "$(api "repos/$GITHUB_REPOSITORY/git/commits/$head" --jq .tree.sha || true)" = "$tree" ] || continue
    run=$(api "repos/$GITHUB_REPOSITORY/actions/workflows/e2e.yml/runs?head_sha=$head&event=pull_request&status=success" --jq '.workflow_runs[0].html_url // empty' || true)
    if [ -n "$run" ]; then
      echo "tested=true"
      say "Exactly these files already passed in $run"
      exit 0
    fi
  done
fi
# On a pull request HEAD is the merge commit, so this is the whole pull request.
# --no-renames also lists the old path of a file that moved out of app/.
changed=$(git -c core.quotePath=false diff --name-only --no-renames HEAD^1 HEAD || echo unknown)
# A push of several commits: the last one alone doesn't tell what changed.
if [ "$GITHUB_EVENT_NAME" = push ] && [ "$BEFORE" != "$(git rev-parse HEAD^1)" ]; then changed=unknown; fi
echo "$changed" >&2
# What goes into the app or the phone tests, less the two files there that don't.
if [ -n "$changed" ] && ! grep -vxE 'gradle/maven-mirror\.init\.gradle|e2e/README\.md' <<<"$changed" |
  grep -qE '^(unknown$|app/|gradle/|e2e/|\.github/actions/build-apk/|(\.github/workflows/e2e\.yml|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|gradlew[^/]*)$)'; then
  if grep -qE '^cloud/(worker|migrations)/' <<<"$changed"; then
    echo "tests=09 20 25"
    say "Of the app and its phone tests nothing changed, but the server did: phone tests 09, 20 and 25 only."
  else
    echo "no_phone=true"
    say "Nothing in the app or its phone tests changed: no phone tests."
  fi
fi
