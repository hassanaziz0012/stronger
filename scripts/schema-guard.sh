#!/usr/bin/env bash
# Fails if a Room schema file that already exists in HEAD was modified.
# That means an entity changed without bumping the database version.
# The build is what rewrites these files, so run it after the build too.
# On CI, or with --release, it also compares with the last release tag, which catches a rewrite
# that has already been committed.
set -euo pipefail
cd "$(dirname "$0")/.."

# unchanged <rev> <where the files come from>
unchanged() {
  local changed
  changed=$(git diff --no-renames --name-only --diff-filter=MD "$1" -- app/schemas)
  [ -z "$changed" ] && return 0
  echo "schema-guard: existing Room schema file(s) modified since $2:" >&2
  echo "$changed" | sed 's/^/  /' >&2
  echo "An entity changed without bumping the Room version. Bump the version in AppDatabase, add an AutoMigration, and keep the old schema JSON unchanged." >&2
  exit 1
}

unchanged HEAD HEAD

[ "${CI:-}" = true ] || [ "${1:-}" = --release ] || exit 0

# The last release: the highest vX.Y.Z tag on origin that isn't newer than this code's version and
# isn't HEAD itself (the release being built).
version=$(sed -n 's/^ *versionName = "\([^"]*\)" *$/\1/p' app/build.gradle.kts)
tags=$(git ls-remote --refs --tags origin 'v*' | sed -n 's|.*refs/tags/\(v[0-9]*\.[0-9]*\.[0-9]*\)$|\1|p' | sort -rV) \
  || { echo "schema-guard: can't list the release tags on origin" >&2; exit 1; }
# CI and cloud checkouts are shallow and have no tags: fetch just the one needed.
depth=()
[ "$(git rev-parse --is-shallow-repository)" = true ] && depth=(--depth=1)
head=$(git rev-parse HEAD)
for tag in $tags; do
  [ "$(printf '%s\n' "${tag#v}" "$version" | sort -V | tail -1)" = "$version" ] || continue
  git rev-parse -q --verify "refs/tags/$tag^{commit}" >/dev/null ||
    git fetch -q --no-tags ${depth[@]+"${depth[@]}"} origin "refs/tags/$tag:refs/tags/$tag"
  [ "$(git rev-parse "refs/tags/$tag^{commit}")" != "$head" ] || continue
  unchanged "refs/tags/$tag" "the release $tag"
  break
done
