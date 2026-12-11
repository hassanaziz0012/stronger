#!/usr/bin/env bash
# Unit tests + debug build, with the warning noise filtered out; then the cloud tests (schema agreement etc.).
# Low-memory flags live in gradle.properties; the JDK in ~/.gradle/gradle.properties.
set -uo pipefail
cd "$(dirname "$0")/.."
scripts/schema-guard.sh || exit $?
python3 .claude/hooks/test_block_emulator.py || exit $?
./gradlew testDebugUnitTest assembleDebug --no-daemon -q 2>&1 | { rg -v '^w: ' || true; } | tail -40
status=${PIPESTATUS[0]}
if [ -d cloud/node_modules ]; then
    (cd cloud && npm test --silent) || { [ "$status" -eq 0 ] && status=1; }
fi
exit "$status"
