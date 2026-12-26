#!/usr/bin/env bash
# Unit tests + debug build, with the warning noise filtered out; then the data skill's tests and the cloud
# tests (schema agreement etc.).
# Low-memory flags live in gradle.properties; the JDK in ~/.gradle/gradle.properties.
set -uo pipefail
cd "$(dirname "$0")/.."
scripts/schema-guard.sh || exit $?
# One Gradle build at a time on this machine, whichever app it's for.
lock=$HOME/.cache/phantom-android-gradle.lock
mkdir -p "$(dirname "$lock")"
flock "$lock" ./gradlew testDebugUnitTest assembleDebug --no-daemon -q 2>&1 | { rg -v '^w: ' || true; } | tail -40
status=${PIPESTATUS[0]}
# Again: the build is what rewrites the schema files.
scripts/schema-guard.sh || { [ "$status" -eq 0 ] && status=1; }
python3 .claude/skills/stronger-data/scripts/test_stronger.py || { [ "$status" -eq 0 ] && status=1; }
if [ -d cloud/node_modules ]; then
    (cd cloud && npm test --silent) || { [ "$status" -eq 0 ] && status=1; }
else
    echo "warning: cloud/node_modules is missing, so the cloud tests were SKIPPED (cd cloud && npm ci)" >&2
fi
exit "$status"
