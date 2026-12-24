#!/usr/bin/env bash
# For release.yml: decides whether the push being built is a release. Prints "new=true|false" and "tag=vX.Y.Z".
# A tag push always is. A branch push is when it changed versionName and that version has no tag yet
# (scripts/release.sh on arch pushes the tag along with the branch, and the tag's own run handles that).
# Uses GITHUB_REF_TYPE, GITHUB_REF_NAME and BEFORE (the branch's commit before the push).
set -euo pipefail
cd "$(dirname "$0")/.."

no() { echo "$*" >&2; echo "new=false"; exit 0; }
name_in() { sed -n 's/^ *versionName = "\([^"]*\)" *$/\1/p'; }

if [ "$GITHUB_REF_TYPE" = tag ]; then
  echo "tag=$GITHUB_REF_NAME"
  echo "new=true"
  exit 0
fi

version=$(name_in <app/build.gradle.kts)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "can't read versionName: '$version'" >&2; exit 1; }
# CI checkouts are shallow: get the commit before the push.
git cat-file -e "$BEFORE^{commit}" 2>/dev/null || git fetch -q --depth=1 origin "$BEFORE"
old=$(git show "$BEFORE:app/build.gradle.kts" | name_in)
[ "$version" != "$old" ] || no "still version $version: not a release"
existing=$(git ls-remote --tags origin "refs/tags/v$version")
[ -z "$existing" ] || no "v$version is already tagged: not releasing it from this push"
echo "version $old -> $version: releasing v$version" >&2
echo "tag=v$version"
echo "new=true"
