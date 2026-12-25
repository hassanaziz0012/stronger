#!/usr/bin/env bash
# Gets a GitHub runner ready for run.sh: the emulator booted, Maestro and (for the cloud tests) the
# Worker's dependencies installed, all at the same time. Only for GitHub's runners.
#   e2e/ci-phone.sh <test number...>      needs MAESTRO_VERSION
#   e2e/ci-phone.sh --install             only the emulator and its system image, for e2e.yml to cache
# API 35, since the API 36 google_apis image lacks Notification.Builder.setRequestPromotedOngoing,
# which crashes the app on start.
set -euo pipefail
[ "${GITHUB_ACTIONS:-}" = true ] || { echo "ci-phone.sh is for GitHub's runners" >&2; exit 1; }
cd "$(dirname "$0")/.."

say() { echo "[${SECONDS}s] $*"; }
sdk=$ANDROID_HOME
image='system-images;android-35;google_apis;x86_64'
tools=$(dirname "$(ls "$sdk"/cmdline-tools/*/bin/sdkmanager | sort -V | tail -1)")

install() {
  if [ -x "$sdk/emulator/emulator" ] && [ -f "$sdk/${image//;//}/system.img" ]; then
    say "the emulator came from the cache"
    return
  fi
  yes 2>/dev/null | "$tools/sdkmanager" --licenses >/dev/null || true
  "$tools/sdkmanager" --install emulator "$image" >/dev/null
  say "the emulator is installed"
}
if [ "${1:-}" = --install ]; then install; exit; fi

maestro() {
  curl -fsSL --retry 3 -o "$RUNNER_TEMP/maestro.zip" "https://github.com/mobile-dev-inc/Maestro/releases/download/cli-$MAESTRO_VERSION/maestro.zip"
  unzip -q "$RUNNER_TEMP/maestro.zip" -d "$RUNNER_TEMP/maestro"
  rm "$RUNNER_TEMP/maestro.zip"
  # maestro_start in lib.sh uses this instead of compiling it itself.
  javac -proc:none -cp "$RUNNER_TEMP/maestro/maestro/lib/*" -d "$RUNNER_TEMP/maestro/server" e2e/MaestroServer.java
  say "Maestro is installed"
}

# Tests 9, 20 and 25 run the real Worker locally (wrangler dev).
worker() {
  cd cloud
  npm ci --no-audit --no-fund --prefer-offline
  # Its first start takes 10 s, later ones less.
  npx --no-install wrangler --version
  npx --no-install wrangler d1 migrations apply stronger --local --persist-to "$RUNNER_TEMP/wrangler" >/dev/null
  say "the Worker's dependencies are installed"
}

emulator() {
  # Let this user use KVM.
  echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null
  sudo udevadm control --reload-rules
  sudo udevadm trigger --name-match=kvm
  install
  echo no | "$tools/avdmanager" create avd -n e2e -k "$image" -d pixel_7 >/dev/null
  # All the cores the runner has. The screen stays the real size: a smaller one saves only a few seconds a
  # test, and the status bar, fixed in pixels, then takes more room.
  printf 'hw.cpu.ncore=4\nhw.ramSize=4096\n' >> "$ANDROID_AVD_HOME/e2e.avd/config.ini"
  nohup "$sdk/emulator/emulator" -port 5554 -avd e2e -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics \
    -gpu swiftshader_indirect -camera-back none -camera-front none > "$RUNNER_TEMP/emulator.log" 2>&1 &
  adb=$sdk/platform-tools/adb
  booted() { [ "$("$adb" -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }
  until booted; do
    [ "$SECONDS" -lt 600 ] || { echo "the emulator didn't boot"; tail -40 "$RUNNER_TEMP/emulator.log"; return 1; }
    sleep 1
  done
  "$adb" -s emulator-5554 shell input keyevent 82 # unlock
  say "the emulator is up"
}

export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$ANDROID_AVD_HOME"
# adb and the emulator aren't on the runner's PATH.
{ echo "$sdk/platform-tools"; echo "$RUNNER_TEMP/maestro/maestro/bin"; } >> "$GITHUB_PATH"
echo "E2E_MAESTRO_CLASSES=$RUNNER_TEMP/maestro/server" >> "$GITHUB_ENV"

maestro & jobs=($!)
emulator & jobs+=($!)
case " $* " in *" 09 "* | *" 20 "* | *" 25 "*) worker & jobs+=($!) ;; esac
for job in "${jobs[@]}"; do wait "$job"; done
