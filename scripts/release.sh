#!/usr/bin/env bash
# Builds the release APK, installs it on the phone and, with --publish, ships a GitHub release.
#
#   scripts/release.sh                      test, build, install on the phone, launch
#   scripts/release.sh --publish            the same, then bump the patch version, add the release
#                                           notes to CHANGELOG.md, commit both, tag, push and create
#                                           the GitHub release with the APK
#   scripts/release.sh --publish --bump minor --notes "Ready-to-progress badges."
#
# Options
#   --publish            bump the version, commit "Release X.Y.Z", tag vX.Y.Z, push, GitHub release.
#                        Needs a clean working tree: commit the work first. Without --ci the APK must be
#                        signed with the same key as the last release.
#   --bump KIND          patch (default), minor or major. Only with --publish.
#   --version X.Y.Z      set the version instead of bumping. Only with --publish.
#   --notes TEXT         release notes. Default: commit subjects since the last tag.
#                        They go into CHANGELOG.md and the GitHub release, where the app's
#                        Settings > Changelog reads them (it shows the part above the changelog-end marker).
#   --notes-file FILE    release notes from a file.
#   --draft              create the GitHub release as a draft. Not with --ci.
#   --ci                 with --publish: bump, commit and push the branch only. The new version starts
#                        the Release workflow (.github/workflows/release.yml), which builds, signs, tags
#                        and publishes on GitHub. For machines without the signing key, and for cloud
#                        sessions, which can't push tags.
#   --push               push the current branch without releasing.
#   --no-install         skip the phone.
#   --no-launch          install without opening the app.
#   --no-tests           skip unit tests.
#   --no-e2e             with --publish: don't wait for a green E2E run of this commit on GitHub.
#   --need-device        fail when no phone is reachable (default: warn and carry on).
#   --dry-run            print what --publish would do after the build, without committing or pushing.
#
# --publish releases from the default branch only, level with origin (a --dry-run works anywhere).
# It fetches first, which turns a shallow clone into a full one.
#
# The APK is signed with the release key from keystore.properties when that file exists, and with
# the debug key otherwise (see app/build.gradle.kts). Either way it must match the key of the copy
# on the phone to install over it and keep its data. Gradle's low-memory settings (no daemon,
# 2 workers, heap, in-process Kotlin compiler) live in gradle.properties.
# ANDROID_SERIAL picks the phone when several are connected.
set -euo pipefail
cd "$(dirname "$0")/.."

publish=0 bump=patch version="" notes="" notes_file="" draft=0 push=0 ci=0
install=1 launch=1 tests=1 need_device=0 dry=0 e2e=1
# The value after an option, or an error naming the option.
need() { [ $# -ge 2 ] || { echo "error: $1 needs a value" >&2; exit 2; }; printf '%s' "$2"; }
while [ $# -gt 0 ]; do
  case "$1" in
    --publish) publish=1 ;;
    --bump) bump=$(need "$@"); shift ;;
    --version) version=$(need "$@"); shift ;;
    --notes) notes=$(need "$@"); shift ;;
    --notes-file) notes_file=$(need "$@"); shift ;;
    --draft) draft=1 ;;
    --ci) ci=1; install=0 ;;
    --push) push=1 ;;
    --no-install) install=0 ;;
    --no-launch) launch=0 ;;
    --no-tests) tests=0 ;;
    --no-e2e) e2e=0 ;;
    --need-device) need_device=1 ;;
    --dry-run) dry=1 ;;
    -h|--help) sed -n '2,/^set -/{/^set -/!p}' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

say() { printf '==> %s\n' "$*"; }
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

gradle_file=app/build.gradle.kts
pkg=app.stronger
apk=app/build/outputs/apk/release/app-release.apk
old_name=$(sed -n 's/^ *versionName = "\([^"]*\)" *$/\1/p' "$gradle_file")
old_code=$(sed -n 's/^ *versionCode = \([0-9][0-9]*\) *$/\1/p' "$gradle_file")
new_name=$old_name

# ---- Checks before anything slow ----
[ $ci = 1 ] && [ $publish = 0 ] && die "--ci needs --publish"
[ $ci = 1 ] && [ $draft = 1 ] && die "--draft doesn't work with --ci: the Release workflow publishes the release"
if [ $publish = 1 ]; then
  [ $ci = 1 ] || command -v gh >/dev/null || die "gh is not installed"
  [ $ci = 1 ] || gh auth status >/dev/null 2>&1 || die "gh is not logged in (gh auth login); checked now so a release can't fail after the tag is pushed"
  [ -z "$(git status --porcelain)" ] || die "working tree is not clean; commit first"
  default=$(git ls-remote --symref origin HEAD | sed -n 's|^ref: refs/heads/\(.*\)\tHEAD$|\1|p') && [ -n "$default" ] \
    || die "can't find origin's default branch"
  # Cloud sessions have shallow, single-branch clones: name the branch to fetch, and get the whole
  # history so the last release tag can be reached.
  deepen=()
  [ "$(git rev-parse --is-shallow-repository)" = true ] && deepen=(--unshallow)
  git fetch -q --tags ${deepen[@]+"${deepen[@]}"} origin "+refs/heads/$default:refs/remotes/origin/$default" || die "git fetch failed"
  if [ $dry = 0 ]; then
    [ "$(git rev-parse --abbrev-ref HEAD)" = "$default" ] \
      || die "not on $default: release from it (git switch $default, or git switch -c $default --no-track origin/$default)"
    [ "$(git rev-parse HEAD)" = "$(git rev-parse "refs/remotes/origin/$default")" ] \
      || die "$default is not level with origin/$default: pull, or get your commits merged, first"
  fi
  last_tag=$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)
  [ -n "$last_tag$notes$notes_file" ] || die "no earlier release tag found, so the notes can't be built from the commits: pass --notes or --notes-file"
  if [ -z "$version" ]; then
    IFS=. read -r major minor patch <<<"$old_name"
    case "$bump" in
      major) version="$((major + 1)).0.0" ;;
      minor) version="$major.$((minor + 1)).0" ;;
      patch) version="$major.$minor.$((patch + 1))" ;;
      *) die "--bump takes patch, minor or major" ;;
    esac
  fi
  [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "version must look like 1.2.3"
  git rev-parse -q --verify "refs/tags/v$version" >/dev/null && die "tag v$version already exists"
  remote_tag=$(git ls-remote --tags origin "refs/tags/v$version") || die "can't check origin for tag v$version"
  [ -z "$remote_tag" ] || die "tag v$version already exists on origin"
  # The end-to-end tests must have passed on this commit. With --ci the Release workflow runs them itself.
  # That run takes a minute when the merged pull request already passed with the same files.
  if [ $e2e = 1 ] && [ $ci = 0 ] && [ $dry = 0 ]; then
    sha=$(git rev-parse HEAD)
    # Commits that change only documents have no run: go by the one before them.
    while run=$(gh run list --workflow e2e.yml --commit "$sha" --event push --limit 1 --json databaseId -q '.[0].databaseId // empty') \
      && [ -z "$run" ] && scripts/docs-only.sh "$sha^1" "$sha"; do sha=$(git rev-parse "$sha^1"); done
    [ -n "$run" ] || die "no E2E run on GitHub for ${sha:0:7}: push it to the default branch first (or pass --no-e2e)"
    say "waiting for the E2E run of ${sha:0:7}: $(gh run view "$run" --json url -q .url)"
    gh run watch "$run" --exit-status --interval 30 >/dev/null || die "the end-to-end tests failed on ${sha:0:7}: gh run view $run --log-failed"
  fi
  new_name=$version
  sed -i "s/^\( *\)versionName = \"$old_name\" *$/\1versionName = \"$new_name\"/; s/^\( *\)versionCode = $old_code *$/\1versionCode = $((old_code + 1))/" "$gradle_file"
  # Until the bump is committed, any failure puts the old version back.
  trap 'git checkout -q -- "$gradle_file" CHANGELOG.md' EXIT
  say "version $old_name ($old_code) -> $new_name ($((old_code + 1)))"
fi

# A phone refuses an update signed with another key, such as the debug key this computer signs with when it
# has no keystore.properties. release.yml makes the same check for --ci. Sets $why when it fails.
check_certificate() {
  local sdk apksigner new old releases prev dir
  sdk=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)}
  apksigner=$(ls -d "$sdk"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)
  [ -n "$apksigner" ] || { why="no apksigner in the Android SDK (set ANDROID_HOME)"; return 1; }
  cert() { "$apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1; }
  new=$(cert "$apk")
  [ -n "$new" ] || { why="could not read the APK's certificate"; return 1; }
  # On its own line, so a failed call isn't taken to mean there is no earlier release.
  releases=$(gh release list --exclude-drafts --limit 20 --json tagName --jq '.[].tagName') || { why="could not list the releases"; return 1; }
  prev=$(grep -vx "v$new_name" <<<"$releases" | head -1 || true)
  [ -n "$prev" ] || { say "no earlier release: certificate not compared"; return 0; }
  dir=$(mktemp -d)
  old=""
  gh release download "$prev" --pattern '*.apk' --dir "$dir" && old=$(cert "$(ls "$dir"/*.apk | head -1)")
  rm -rf "$dir"
  [ -n "$old" ] || { why="could not read $prev's certificate"; return 1; }
  [ "$new" = "$old" ] || { why="signed with a different key than $prev, so the phone could not update (is keystore.properties there?)"; return 1; }
  say "signed with the same key as $prev"
}

# ---- Build ----
# An entity changed without a Room version bump shows up as a modified existing schema file.
# When publishing, compare with the last release too.
schema_guard() {
  local args=()
  [ $publish = 1 ] && args=(--release)
  scripts/schema-guard.sh ${args[@]+"${args[@]}"} || die "Room schema check failed"
}
schema_guard
# With --ci the build runs on GitHub; only the schema check runs here.
if [ $ci = 0 ]; then
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}
tasks=(assembleRelease)
[ $tests = 1 ] && tasks=(testDebugUnitTest "${tasks[@]}")
say "gradle ${tasks[*]}"
log=$(mktemp)
# One Gradle build at a time on this machine, whichever app it's for.
lock=$HOME/.cache/phantom-android-gradle.lock
mkdir -p "$(dirname "$lock")"
# Low-memory settings come from gradle.properties; --no-daemon is a harmless belt and braces.
# R8 needs more heap than the default: 2g for this run.
if ! flock "$lock" ./gradlew "${tasks[@]}" --no-daemon -Dorg.gradle.jvmargs=-Xmx2g -q >"$log" 2>&1; then
  grep -v '^w: ' "$log" | tail -40
  rm -f "$log"
  die "build failed"
fi
rm -f "$log"
# Again: the build is what rewrites the schema files.
schema_guard
say "built $apk ($(du -h "$apk" | cut -f1))"
# Before anything is installed, committed or pushed. A dry run only says so, to still show the rest.
if [ $publish = 1 ] && ! check_certificate; then
  [ $dry = 1 ] || die "$why"
  say "dry run: a real release would stop here: $why"
fi
fi

# ---- Phone ----
device() { adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }'; }
connect() {
  [ -n "$(device)" ] && return 0
  # Wireless debugging: already-paired phones announce an ip:port to connect to.
  local target
  target=$(adb mdns services 2>/dev/null | awk '/_adb-tls-connect/ { print $NF; exit }')
  [ -n "$target" ] && adb connect "$target" >/dev/null 2>&1 && sleep 1
  [ -n "$(device)" ]
}
installed="not installed"
if [ $install = 1 ]; then
  if connect; then
    export ANDROID_SERIAL=${ANDROID_SERIAL:-$(device)}
    say "installing on $ANDROID_SERIAL"
    if ! out=$(adb install -r "$apk" 2>&1); then
      printf '%s\n' "$out" >&2
      die "adb install failed (a signature mismatch means the phone has an app signed with a different key: uninstall it first, which erases its data, or sign with the same key)"
    fi
    printf '%s\n' "$out" | tail -1
    installed="installed $(adb shell dumpsys package $pkg | sed -n 's/.*versionName=//p' | head -1)"
    if [ $launch = 1 ]; then
      adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    fi
  elif [ $need_device = 1 ]; then
    die "no phone reachable over adb (pair or reconnect wireless debugging)"
  else
    say "no phone reachable over adb: skipped the install"
    installed="no phone"
  fi
fi

# ---- GitHub ----
branch=$(git rev-parse --abbrev-ref HEAD)
if [ $publish = 1 ]; then
  if [ -n "$notes_file" ]; then
    notes=$(cat "$notes_file")
  elif [ -z "$notes" ]; then
    notes=$(git log --no-merges --pretty='- %s' ${last_tag:+"$last_tag"..HEAD} | grep -v '^- Release [0-9]' || true)
  fi
  [ -n "$notes" ] || notes="- Small fixes and improvements."
  asset="stronger-$new_name.apk"
  # The app's changelog shows what's above the marker; the install note below it is for GitHub visitors.
  body="$notes

<!-- changelog-end -->

Install \`$asset\` on a phone running Android 13 or newer. The APK is not from the Play Store, so Android or Play Protect may ask you to confirm the install."
  if [ $dry = 1 ]; then
    say "dry run: would commit, tag v$new_name, push $branch and release $asset with:"
    printf '%s\n' "$body"
    exit 0
  fi
  # Newest first, under the file's intro (everything before the first "## " heading).
  section="## $new_name ($(date +%Y-%m-%d))

$notes
"
  section="$section" awk '!done && /^## / { print ENVIRON["section"]; done = 1 } { print } END { if (!done) print "\n" ENVIRON["section"] }' CHANGELOG.md >CHANGELOG.md.tmp
  mv CHANGELOG.md.tmp CHANGELOG.md
  git commit -q -m "Release $new_name" -- "$gradle_file" CHANGELOG.md
  trap - EXIT
  if [ $ci = 1 ]; then
    say "pushing $branch"
    git push -q origin "$branch" || die "push failed, so nothing was pushed; the version commit is only local. If $branch moved on origin, undo it (git reset --hard HEAD~1), pull and run again; otherwise fix the cause and run: git push origin $branch"
    say "pushed $new_name: the Release workflow on GitHub builds, signs, tags and publishes stronger-$new_name.apk"
    say "done: $new_name"
    exit 0
  fi
  # The Release workflow can't see a draft release, so the tag says so: nothing then waits for it to be published.
  if [ $draft = 1 ]; then git tag -a -m "Stronger $new_name (draft)" "v$new_name"; else git tag "v$new_name"; fi
  say "pushing $branch and v$new_name"
  # Atomic: a rejected branch must not leave the tag behind, since the tag alone starts the Release workflow.
  git push -q --atomic origin "$branch" "v$new_name" || die "push failed, so nothing was pushed; the version commit and tag v$new_name are only local. If $branch moved on origin, undo them (git tag -d v$new_name && git reset --hard HEAD~1), pull and run again; otherwise fix the cause and run: git push --atomic origin $branch v$new_name && gh release create v$new_name <apk>"
  out=$(mktemp -d)
  cp "$apk" "$out/$asset"
  flags=()
  [ $draft = 1 ] && flags+=(--draft)
  url=$(gh release create "v$new_name" "$out/$asset" --title "Stronger $new_name" --notes "$body" ${flags[@]+"${flags[@]}"}) \
    || die "pushed v$new_name but the GitHub release failed; retry: gh release create v$new_name $out/$asset --title 'Stronger $new_name'"
  rm -rf "$out"
  say "released $url"
elif [ $push = 1 ]; then
  say "pushing $branch"
  git push -q origin "$branch"
fi

say "done: $new_name, $installed"
