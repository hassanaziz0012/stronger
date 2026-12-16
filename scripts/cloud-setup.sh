#!/usr/bin/env bash
# Cloud-session bootstrap (run by the SessionStart hook when CLAUDE_CODE_REMOTE=true; safe to rerun).
# Installs the Android SDK, accepts licences, writes local.properties, points Gradle at a Maven Central
# mirror (Central rate-limits cloud IPs with 429) and warms the Gradle cache. All output goes to
# /tmp/stronger-setup.log so it costs no tokens; only one status line is printed.
set -uo pipefail
cd "$(dirname "$0")/.."
LOG=/tmp/stronger-setup.log
exec 3>&1 >>"$LOG" 2>&1
say() { echo "$*" >&3; }
set -x

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
MIRROR="${STRONGER_MAVEN_MIRROR:-https://maven-central.storage-download.googleapis.com/maven2/}"
CMDLINE_ZIP="commandlinetools-linux-11076708_latest.zip"

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    tmp=$(mktemp -d)
    curl -fsSL --retry 3 -o "$tmp/c.zip" "https://dl.google.com/android/repository/$CMDLINE_ZIP" \
        && unzip -q "$tmp/c.zip" -d "$tmp/x" \
        && mkdir -p "$SDK/cmdline-tools" && mv "$tmp/x/cmdline-tools" "$SDK/cmdline-tools/latest" \
        || { say "stronger setup FAILED downloading SDK; see $LOG"; exit 0; }
    rm -rf "$tmp"
fi
SM="$SDK/cmdline-tools/latest/bin/sdkmanager"
yes | "$SM" --licenses >/dev/null
# compileSdk 37 is named android-37.0 in the SDK repository
[ -d "$SDK/platforms/android-37.0" ] || "$SM" "platforms;android-37.0" "platform-tools"

echo "sdk.dir=$SDK" > local.properties
# persist for the session's Bash tool
if [ -n "${CLAUDE_ENV_FILE:-}" ]; then
    echo "export ANDROID_HOME=$SDK" >> "$CLAUDE_ENV_FILE"
    echo "export ANDROID_SDK_ROOT=$SDK" >> "$CLAUDE_ENV_FILE"
fi

mkdir -p ~/.gradle/init.d
cat > ~/.gradle/init.d/mirror.gradle <<GRADLE
// Swap Maven Central for a mirror (rate limits). Written by scripts/cloud-setup.sh.
settingsEvaluated { s ->
    def swap = { repos -> repos.all { r ->
        if (r instanceof MavenArtifactRepository && r.url.host == 'repo.maven.apache.org') r.url = uri('$MIRROR')
    } }
    swap(s.pluginManagement.repositories)
    swap(s.dependencyResolutionManagement.repositories)
}
GRADLE

(cd cloud && [ ! -d node_modules ] && npm ci --silent) || true

# warm the Gradle cache (downloads deps, Robolectric android-all jar via the test mirror property)
ANDROID_HOME="$SDK" ./gradlew assembleDebug testDebugUnitTest --no-daemon -q --continue \
    || say "stronger setup: warm-up build failed; see $LOG"
say "stronger setup done (SDK at $SDK, Maven mirror active). Run scripts/check.sh to verify."
