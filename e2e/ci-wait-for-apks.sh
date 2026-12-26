#!/usr/bin/env bash
# For the phone jobs in e2e.yml, which start before the APKs are built: waits for them and puts them in
# app/build/outputs/apk. Gives up when every build of an APK failed (each leaves an artifact that says so).
# Test 23 needs no APK, only published releases: with RELEASE set to a tag it waits until that is out.
#   e2e/ci-wait-for-apks.sh <test number...>      needs GH_TOKEN
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$*" = 23 ]; then
  [ -n "${RELEASE:-}" ] || exit 0
  until [ "$(gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .tag_name 2>/dev/null)" = "$RELEASE" ]; do
    publish=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" --jq '.jobs[] | select(.name == "publish") | .conclusion // empty' 2>/dev/null || true)
    case "$publish" in '' | success) ;; *) echo "::error::$RELEASE wasn't published ($publish)"; exit 1 ;; esac
    [ "$SECONDS" -lt 1500 ] || { echo "::error::$RELEASE isn't out after 25 minutes"; exit 1; }
    sleep 5
  done
  echo "$RELEASE is out after ${SECONDS}s"
  exit 0
fi
wanted=(e2e)
case " $* " in *" 08 "*) wanted+=(release) ;; esac

dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
echo '{"artifacts":[]}' > "$dir/list.json"
etag=""

# Asks again only for what changed: GitHub doesn't count an unchanged answer (304) towards the limit
# on requests, which all the jobs of the repository share.
refresh() {
  local code
  code=$(curl -sS -m 20 -o "$dir/new" -D "$dir/headers" -w '%{http_code}' \
    -H "Authorization: Bearer $GH_TOKEN" -H 'Accept: application/vnd.github+json' ${etag:+-H "If-None-Match: $etag"} \
    "$GITHUB_API_URL/repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/artifacts?per_page=100") || return 0
  [ "$code" = 200 ] || { [ "$code" = 304 ] || echo "GitHub answered $code"; return 0; }
  mv "$dir/new" "$dir/list.json"
  etag=$(tr -d '\r' < "$dir/headers" | sed -n 's/^[Ee][Tt][Aa][Gg]: //p')
}

# The newest one: a job that's run again uploads it again.
artifact() { jq -r --arg n "$1" '[.artifacts[] | select((.name | startswith($n)) and (.expired | not))] | sort_by(.created_at) | last | .id // empty' "$dir/list.json"; }

# How many of a variant's builds have said they failed (a job that's run again says it under a new number).
failures() {
  jq -r --arg n "failed-$1-$GITHUB_RUN_ATTEMPT-" '[.artifacts[] | select((.name | startswith($n)) and (.expired | not)) | .name] | unique | length' "$dir/list.json"
}

for variant in "${wanted[@]}"; do
  # As many as the app job in e2e.yml starts: one failing leaves the other's APK still coming.
  copies=1
  [ "$variant" != e2e ] || copies=2
  until id=$(artifact "apk-$variant-"); [ -n "$id" ]; do
    [ "$(failures "$variant")" -lt "$copies" ] || { echo "::error::the $variant APK didn't build"; exit 1; }
    [ "$SECONDS" -lt 1200 ] || { echo "::error::no $variant APK after 20 minutes"; exit 1; }
    sleep 3
    refresh
  done
  curl -fsSL --retry 5 --retry-all-errors -m 120 -H "Authorization: Bearer $GH_TOKEN" -o "$dir/$variant.zip" \
    "$GITHUB_API_URL/repos/$GITHUB_REPOSITORY/actions/artifacts/$id/zip"
  mkdir -p "app/build/outputs/apk/$variant"
  unzip -qo "$dir/$variant.zip" -d "app/build/outputs/apk/$variant"
  [ -f "app/build/outputs/apk/$variant/app-$variant.apk" ] || { echo "::error::artifact $id has no app-$variant.apk"; exit 1; }
  echo "got the $variant APK after ${SECONDS}s"
done
