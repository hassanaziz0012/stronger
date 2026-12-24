#!/usr/bin/env bash
# Runs the end-to-end tests against an Android emulator.
#
#   e2e/run.sh              # every test present, except 23 and 24
#   e2e/run.sh 01           # one test
#   e2e/run.sh 01 05 13     # several
#
# Needs: adb on PATH with one emulator-* device (or E2E_SERIAL set), the e2e APK
# (app/build/outputs/apk/e2e/app-e2e.apk, or E2E_APK), maestro on PATH, java 17+, python3, curl.
# It refuses to run against anything that is not an emulator: the Pixel holds real data.
#
# Writes $E2E_OUT/NN/run.log, junit.xml and (on failure) screen.png, hierarchy.txt, logcat.txt
# and maestro/. Prints a summary table and appends it to $GITHUB_STEP_SUMMARY.
# Continues after a failure and exits non-zero if any test failed. Nothing is retried.
set -uo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$E2E_DIR")"
export E2E_DIR ROOT
export APP_ID=app.stronger.e2e
export E2E_OUT="${E2E_OUT:-$ROOT/e2e/out}"
export E2E_APK="${E2E_APK:-$ROOT/app/build/outputs/apk/e2e/app-e2e.apk}"

case "${1-}" in
  -h|--help) sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
esac

die() { echo "e2e: $*" >&2; exit 1; }

for tool in adb java python3 curl; do
  command -v "$tool" >/dev/null || die "$tool is not on PATH"
done

# --- pick and check the device ------------------------------------------------------------------

if [ -n "${E2E_SERIAL:-}" ]; then
  E2E_SERIAL="$E2E_SERIAL"
else
  E2E_SERIAL=$(adb devices 2>/dev/null | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1; exit }')
fi
[ -n "$E2E_SERIAL" ] || die "no emulator-* device in 'adb devices'; start an AVD or set E2E_SERIAL"
case "$E2E_SERIAL" in
  emulator-*) ;;
  *) die "refusing to run on '$E2E_SERIAL': only emulator-* serials are allowed (the Pixel has real data)" ;;
esac
qemu=$(adb -s "$E2E_SERIAL" shell getprop ro.kernel.qemu 2>/dev/null | tr -d '\r\n')
[ "$qemu" = "1" ] || die "refusing to run on '$E2E_SERIAL': ro.kernel.qemu is '$qemu', not an Android emulator"
command -v maestro >/dev/null || die "maestro is not on PATH"
export E2E_SERIAL
# shellcheck source=e2e/lib.sh
source "$E2E_DIR/lib.sh"

adb -s "$E2E_SERIAL" shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$E2E_SERIAL" shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
adb -s "$E2E_SERIAL" shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true
# No "Pixel Launcher isn't responding" pop-ups over the app. Crashes and ANRs of the app itself are
# still caught, from logcat.
adb -s "$E2E_SERIAL" shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true

# Right after booting, Android is still busy setting itself up and now and then kills Maestro's helper
# app before a flow's first step. Get that over with on a flow that tests nothing. The tests
# themselves are still never retried.
warm_up() {
  local dir n
  dir=$(mktemp -d)
  printf 'appId: com.android.settings\n---\n- launchApp\n' > "$dir/warm-up.yaml"
  for n in 1 2 3 4; do
    if maestro_start && maestro_ flow "$dir/warm-up.yaml" "$dir/out"; then
      echo "e2e: Maestro is ready (try $n)"
      break
    fi
    echo "e2e: Maestro isn't ready yet (try $n)"
    tail -5 "$E2E_OUT/maestro-server.log"
    sleep 5
  done
  case "${E2E_AOT:-}" in *sys*)
    local p t0
    for p in com.google.android.inputmethod.latin com.google.android.documentsui com.android.systemui; do
      t0=$SECONDS; echo "$p: $(adb -s "$E2E_SERIAL" shell cmd package compile -m speed -f $p) $((SECONDS-t0))s"
    done
    adb -s "$E2E_SERIAL" shell am force-stop com.google.android.inputmethod.latin
    ;;
  esac
  # Android's file picker takes 6 s to come up the first time. It's no part of the app.
  adb -s "$E2E_SERIAL" shell am start -W -a android.intent.action.OPEN_DOCUMENT -c android.intent.category.OPENABLE -t '*/*' >/dev/null 2>&1 || true
  adb -s "$E2E_SERIAL" shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
  adb -s "$E2E_SERIAL" shell am force-stop com.android.settings >/dev/null 2>&1 || true
  rm -rf "$dir"
}

# --- choose the tests ---------------------------------------------------------------------------

all_ids() {
  local f
  for f in "$E2E_DIR"/flows/[0-9][0-9]-*.yaml "$E2E_DIR"/flows/[0-9][0-9]-*.sh; do
    [ -e "$f" ] || continue
    basename "$f" | cut -c1-2
  done | sort -u
}

normalize_id() {
  local a id
  a=$(basename "$1")
  a=${a%.yaml}
  a=${a%.sh}
  id=${a%%-*}
  case "$id" in ''|*[!0-9]*) die "not a test id: $1 (expected NN or NN-name)" ;; esac
  printf '%02d\n' "$((10#$id))"
}

if [ $# -gt 0 ]; then
  ids=()
  for arg in "$@"; do ids+=("$(normalize_id "$arg")"); done
else
  mapfile -t ids < <(all_ids | grep -Ev '^(23|24)$')
fi
[ "${#ids[@]}" -gt 0 ] || die "no tests to run (looked in $E2E_DIR/flows)"
mkdir -p "$E2E_OUT"

# --- one test -----------------------------------------------------------------------------------

results=()

junit_write() {
  local out=$1 id=$2 name=$3 secs=$4 status=$5 reason=$6 log=$7 hier=$8
  OUT="$out" TID="$id" TNAME="$name" SECS="$secs" STATUS="$status" REASON="$reason" LOG="$log" HIER="$hier" python3 - <<'PY'
import os, xml.sax.saxutils as su

def read(path, limit):
    try:
        with open(path, errors="replace") as f:
            return f.read()[-limit:]
    except OSError:
        return ""

status = os.environ["STATUS"]
secs = os.environ["SECS"]
failed = status != "0"
reason = su.escape(os.environ["REASON"] or ("exit " + status))
body = su.escape(read(os.environ["LOG"], 8000))
hier = su.escape(read(os.environ["HIER"], 30000))
name = su.escape(os.environ["TID"] + "-" + os.environ["TNAME"])
with open(os.path.join(os.environ["OUT"], "junit.xml"), "w") as f:
    f.write('<?xml version="1.0" encoding="UTF-8"?>\n')
    f.write(f'<testsuite name="e2e-{os.environ["TID"]}" tests="1" failures="{1 if failed else 0}" errors="0" time="{secs}">\n')
    f.write(f'  <testcase classname="e2e" name="{name}" time="{secs}">\n')
    if failed:
        f.write(f'    <failure message="{reason}">{body}</failure>\n')
    f.write(f'  </testcase>\n  <system-out>{hier}</system-out>\n</testsuite>\n')
PY
}

run_one() {
  local id=$1
  local yaml sh name seed out log status started ended secs crash reason
  yaml=$(ls "$E2E_DIR"/flows/"$id"-*.yaml 2>/dev/null | head -1 || true)
  sh=$(ls "$E2E_DIR"/flows/"$id"-*.sh 2>/dev/null | head -1 || true)
  if [ -z "$yaml" ] && [ -z "$sh" ]; then
    echo "e2e: test $id: no flow in $E2E_DIR/flows" >&2
    results+=("$id|$id-missing|FAIL|0|no flow file")
    return 1
  fi
  name=$(basename "${sh:-$yaml}")
  name=${name%.*}
  out="$E2E_OUT/$id"
  rm -rf "$out"
  mkdir -p "$out"
  log="$out/run.log"
  seed=$(sed -n 's/^# *seed: *//p' "$yaml" 2>/dev/null | head -1 | tr -d '\r')
  [ "$seed" = "none" ] && seed=""

  # Between tests only: a Maestro that dies during a test fails that test.
  if ! maestro_ready; then
    echo "e2e: Maestro stopped after the last test; starting it again"
    maestro_start || true
  fi

  echo "::group::e2e $id - $name"
  started=$(date +%s)
  (
    set -e
    export E2E_TEST_OUT="$out" E2E_TEST_ID="$id" E2E_TEST_NAME="$name"
    # shellcheck source=e2e/lib.sh
    source "$E2E_DIR/lib.sh"
    echo "test $id: $name at $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    # Whatever the test before left open: the notification shade, a system screen.
    adb_ shell cmd statusbar collapse >/dev/null 2>&1 || true
    adb_ shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
    adb_ uninstall app.stronger >/dev/null 2>&1 || true # tests 8 and 23
    fresh_app
    logcat_clear
    if [ -n "$seed" ]; then
      put_seed "$seed"
      echo "seed: $seed -> $SEED_DEVICE_PATH"
    fi
    if [ -n "$sh" ]; then
      echo "+ $sh"
      source "$sh"
    else
      flow "$yaml"
    fi
  ) 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  ended=$(date +%s)
  secs=$((ended - started))

  logcat_save "$out/logcat.txt"
  crash=$(logcat_crash "$out/logcat.txt" 2>/dev/null || true)
  reason=""
  if [ -n "$crash" ]; then
    reason="crash or ANR in logcat"
    [ "$status" -eq 0 ] && status=1
    printf '\n--- app crash or ANR in logcat ---\n%s\n' "$crash" | tee -a "$log"
  fi

  if [ "$status" -ne 0 ]; then
    if [ -z "$reason" ]; then
      reason=$(grep -Eo -- '^(\[Failed\]|FAIL:).*' "$log" 2>/dev/null | tail -1 || true)
      [ -n "$reason" ] || reason="exit $status"
    fi
    screenshot "$out/screen.png"
    hierarchy_text > "$out/hierarchy.txt" 2>&1 || true
    echo "::endgroup::"
    echo "::group::e2e $id failed - screen (bounds, text, description, id, states)"
    cat "$out/hierarchy.txt"
    echo "::endgroup::"
    echo "--- last 40 lines of $log ---"
    tail -40 "$log"
    echo "e2e: FAIL $id ($name) after ${secs}s: $reason. Artifacts: $out"
  else
    echo "::endgroup::"
    echo "e2e: PASS $id ($name) in ${secs}s"
  fi
  junit_write "$out" "$id" "$name" "$secs" "$status" "$reason" "$log" "$out/hierarchy.txt"

  if [ "$status" -ne 0 ]; then
    results+=("$id|$name|FAIL|$secs|$reason")
    return 1
  fi
  results+=("$id|$name|PASS|$secs|")
  return 0
}

trap maestro_stop EXIT
warm_up
# The first start of wrangler (tests 9, 20 and 25) takes 10 s, later ones less.
case " ${ids[*]} " in *" 09 "* | *" 20 "* | *" 25 "*) E2E_TEST_OUT="$E2E_OUT" worker_start && worker_stop || true ;; esac
# On GitHub the emulator starts while the APKs are still being built.
if [ -n "${E2E_WAIT_FOR:-}" ]; then
  "$E2E_WAIT_FOR" "${ids[@]}" || die "no APKs to test"
fi

failed=0
# Not `run_one ... || ...`: that would switch `set -e` off inside the test, so a failed step in a
# .sh test would be ignored.
for id in "${ids[@]}"; do
  run_one "$id"
  [ $? -eq 0 ] || failed=$((failed + 1))
done

# --- summary ------------------------------------------------------------------------------------

summary="$E2E_OUT/summary.md"
{
  echo "### End-to-end tests"
  echo
  echo "| Test | Result | Time |"
  echo "|---|---|---|"
  for r in "${results[@]}"; do
    IFS='|' read -r id name st secs reason <<EOF
$r
EOF
    if [ "$st" = "PASS" ]; then
      echo "| $id $name | PASS | ${secs}s |"
    else
      echo "| $id $name | **FAIL** ($reason) | ${secs}s |"
    fi
  done
} > "$summary"
echo
cat "$summary"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  cat "$summary" >> "$GITHUB_STEP_SUMMARY"
fi

if [ "$failed" -gt 0 ]; then
  echo "e2e: $failed of ${#ids[@]} test(s) failed"
  exit 1
fi
echo "e2e: all ${#ids[@]} test(s) passed"
