#!/usr/bin/env bash
# Shared helpers for the end-to-end tests.
#
# Sourced by e2e/run.sh (which sets E2E_SERIAL, E2E_DIR, ROOT, E2E_OUT, E2E_TEST_OUT) and by every
# e2e/flows/NN-*.sh script. A YAML flow cannot call these; it gets the same tools as Maestro
# commands (see e2e/shared/ and e2e/README.md).
#
# Everything that talks to the phone goes through adb_(), which always passes -s "$E2E_SERIAL".

APP_ID="app.stronger.e2e"
: "${E2E_SERIAL:?E2E_SERIAL is not set (run through e2e/run.sh)}"
: "${E2E_DIR:?E2E_DIR is not set (run through e2e/run.sh)}"
ROOT="${ROOT:-$(cd "$E2E_DIR/.." && pwd)}"
export APP_ID ROOT E2E_DIR

E2E_OUT="${E2E_OUT:-$ROOT/e2e/out}"
E2E_APK="${E2E_APK:-$ROOT/app/build/outputs/apk/e2e/app-e2e.apk}"
E2E_TEST_OUT="${E2E_TEST_OUT:-$E2E_OUT/_manual}"

# The local Worker's made-up tokens. Never the real ones (cloud/.secrets is off limits).
E2E_SYNC_TOKEN="${E2E_SYNC_TOKEN:-e2e-sync-token}"
E2E_EDIT_TOKEN="${E2E_EDIT_TOKEN:-e2e-edit-token}"
E2E_READ_TOKEN="${E2E_READ_TOKEN:-e2e-read-token}"
E2E_WORKER_PORT="${E2E_WORKER_PORT:-8787}"
E2E_WORKER_LOCAL_URL="http://127.0.0.1:${E2E_WORKER_PORT}"   # from this machine
E2E_WORKER_PHONE_URL="http://10.0.2.2:${E2E_WORKER_PORT}"   # from the emulator

SEED_NAME="stronger-seed.json"
SEED_DEVICE_PATH="/sdcard/Download/$SEED_NAME"

die() { echo "e2e: $*" >&2; exit 1; }

# --- adb ----------------------------------------------------------------------------------------

# Every device call goes through here, so it always has an explicit serial.
adb_() { adb -s "$E2E_SERIAL" "$@"; }

# Escapes a literal string for use as a Maestro text selector (which is a full-match regex).
#   flow flows/01-first-workout.yaml -e EXERCISE="$(rx 'Bench Press (Barbell)')"
rx() { printf '%s' "$1" | sed -e 's/[][\.^$*+?(){}|\\]/\\&/g'; }

# --- app ----------------------------------------------------------------------------------------

grant_notifications() {
  adb_ shell pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
}

# Uninstall and install the e2e APK, then grant the notification permission the live workout asks for.
fresh_app() {
  local apk="${1:-$E2E_APK}"
  [ -f "$apk" ] || die "APK not found: $apk (build it with ./gradlew assembleE2e)"
  adb_ uninstall "$APP_ID" >/dev/null 2>&1 || true
  adb_ install -r "$apk" >/dev/null || die "install failed: $apk"
  grant_notifications
}

# Wipe the app's data instead of reinstalling it (faster, same result).
app_clear() {
  adb_ shell pm clear "$APP_ID" >/dev/null || die "pm clear failed"
  grant_notifications
}

app_stop() { adb_ shell am force-stop "$APP_ID"; }
app_focused() { adb_ shell dumpsys window 2>/dev/null | grep 'mCurrentFocus=' | grep -qF "$APP_ID/"; }

# Starts the app without Maestro (whose launchApp grants every permission) and waits until its window
# takes touches. Right after boot Android sometimes leaves the screen black with no window to touch,
# although the app is running and Maestro can read its text; starting it again clears that.
app_start() {
  local try
  for try in 1 2 3; do
    adb_ shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
    if wait_until 30 app_focused; then return 0; fi
    echo "e2e: $APP_ID has no focused window (try $try): $(adb_ shell dumpsys window | grep -E 'mCurrentFocus=|mFocusedApp=' | tr -s ' \r\n' ' ')"
    app_stop
  done
  fail "$APP_ID never got a window on screen"
}

# --- seeds --------------------------------------------------------------------------------------

# load_seed <scenario>
# Starts the e2e build off with a seed scenario: the same as restoring it under Settings, without the
# 20 s of tapping (app/src/e2e/.../SeedProvider.kt). Tests 7 and 8 go through the screens.
load_seed() {
  local tmp said uri="content://$APP_ID.seed"
  tmp=$(mktemp -d)
  python3 "$E2E_DIR/seed.py" "$1" -o "$tmp/seed.json" >/dev/null || { rm -rf "$tmp"; die "seed.py $1 failed"; }
  adb_ shell content write --uri "$uri/seed" < "$tmp/seed.json" || { rm -rf "$tmp"; die "couldn't hand the app the $1 seed"; }
  rm -rf "$tmp"
  said=$(adb_ shell content call --uri "$uri" --method restore 2>&1 | tr -d '\r')
  case "$said" in *restored=*) echo "seed $1: ${said#*restored=}" ;; *) fail "the app didn't take the $1 seed: $said" ;; esac
}

# Generates the seed scenario with e2e/seed.py and puts it where restore-seed.yaml looks for it.
put_seed() {
  local scenario=$1 tmp
  tmp=$(mktemp -d)
  python3 "$E2E_DIR/seed.py" "$scenario" -o "$tmp/seed.json" >/dev/null || { rm -rf "$tmp"; die "seed.py $scenario failed"; }
  adb_ shell rm -f "$SEED_DEVICE_PATH" >/dev/null 2>&1 || true
  adb_ push "$tmp/seed.json" "$SEED_DEVICE_PATH" >/dev/null || { rm -rf "$tmp"; die "push of $SEED_DEVICE_PATH failed"; }
  rm -rf "$tmp"
  # Android's file picker lists what the media store knows, which right after booting can lag behind.
  adb_ shell content call --uri content://media --method scan_file --arg "$SEED_DEVICE_PATH" >/dev/null 2>&1 || true
  wait_until 60 seed_listed || fail "Android never listed $SEED_NAME"
}
seed_listed() { adb_ shell "content query --uri content://media/external/file --projection _display_name --where \"_display_name='$SEED_NAME'\"" 2>/dev/null | grep -q "$SEED_NAME"; }

# check_backup <scenario> [workout name...]
# Pulls the backup the app just saved in Downloads and checks it holds everything in the seed
# scenario, set for set, plus exactly the named workouts.
check_backup() {
  local scenario=$1 dir="$E2E_TEST_OUT/backup" name; shift
  mkdir -p "$dir"
  name=$(adb_ shell ls /sdcard/Download | tr -d '\r' | grep '^stronger-backup-.*\.json$' | head -1 || true)
  [ -n "$name" ] || fail "no stronger-backup-*.json in /sdcard/Download"
  adb_ pull "/sdcard/Download/$name" "$dir/backup.json" >/dev/null || fail "could not pull $name"
  adb_ pull "$SEED_DEVICE_PATH" "$dir/seed.json" >/dev/null || fail "could not pull the seed"
  python3 - "$dir/backup.json" "$dir/seed.json" "$@" <<'PY' || fail "the backup doesn't match the $scenario seed"
import json, sys
backup, seed = (json.load(open(p)) for p in sys.argv[1:3])
extra = sorted(sys.argv[3:])
problems = []
for key in ("workouts", "templates", "exercises", "measurements"):
    print(f"{key}: {len(seed.get(key, []))} in the seed, {len(backup.get(key, []))} in the backup")
starts = {w["startedAt"] for w in seed["workouts"]}
added = sorted(w["name"] for w in backup["workouts"] if w["startedAt"] not in starts)
if added != extra:
    problems.append(f"workouts besides the seed's: expected {extra}, got {added}")
have = {w["startedAt"]: w for w in backup["workouts"]}
for w in seed["workouts"]:
    b = have.get(w["startedAt"])
    if b is None:
        problems.append(f"workout {w['name']} is gone")
    elif b["name"] != w["name"]:
        problems.append(f"workout {w['name']} is now called {b['name']}")
def sets(d):
    ids = {w["id"] for w in d["workouts"] if w["startedAt"] in starts}
    return sorted((s["workoutId"], s["exerciseIndex"], s["setIndex"], s.get("weightKg"), s.get("reps"), s.get("seconds")) for s in d["sets"] if s["workoutId"] in ids)
if len(sets(backup)) != len(sets(seed)):
    problems.append(f"sets: {len(sets(seed))} became {len(sets(backup))}")
elif [x[3:] for x in sets(backup)] != [x[3:] for x in sets(seed)]:
    problems.append("some sets changed their numbers")
for key in ("templates", "exercises"):
    gone = {x["name"] for x in seed[key]} - {x["name"] for x in backup[key]}
    if gone:
        problems.append(f"{key} gone: {sorted(gone)}")
if len(backup["measurements"]) != len(seed["measurements"]):
    problems.append("body measurements changed")
for p in problems:
    print("problem:", p)
sys.exit(1 if problems else 0)
PY
}

# --- published releases -------------------------------------------------------------------------

E2E_REPO="${GITHUB_REPOSITORY:-hassanaziz0012/stronger}"

# release_tag latest|previous  -> the tag of the newest (or the one before it) published release.
release_tag() {
  local n=1; [ "$1" = previous ] && n=2
  gh release list --repo "$E2E_REPO" --exclude-drafts --exclude-pre-releases --limit 5 --json tagName --jq '.[].tagName' | sed -n "${n}p"
}

# download_release latest|previous <dir>  -> its APK, as published, in <dir>.
download_release() {
  local tag; tag=$(release_tag "$1")
  [ -n "$tag" ] || fail "no $1 release on GitHub"
  mkdir -p "$2"
  gh release download "$tag" --repo "$E2E_REPO" --pattern '*.apk' --dir "$2" || fail "could not download the APK of $tag"
}

# resign_apks <dir> <apk...>  -> <dir>/signed-1.apk, signed-2.apk, ... all signed with one new throwaway key.
resign_apks() {
  local dir=$1 signer n=0 apk; shift
  signer=$(ls -d "${ANDROID_HOME:?}"/build-tools/*/apksigner | sort -V | tail -1)
  rm -f "$dir/throwaway.jks"
  keytool -genkeypair -keystore "$dir/throwaway.jks" -storepass throwaway -keypass throwaway -alias e2e \
    -keyalg RSA -keysize 2048 -validity 30 -dname CN=e2e >/dev/null 2>&1 || fail "keytool failed"
  for apk in "$@"; do
    n=$((n + 1))
    "$signer" sign --ks "$dir/throwaway.jks" --ks-pass pass:throwaway --out "$dir/signed-$n.apk" "$apk" || fail "could not sign $apk"
  done
}

# --- maestro ------------------------------------------------------------------------------------

# One Maestro stays open for the whole run (MaestroServer.java); these talk to it.
E2E_MAESTRO_SOCKET="${E2E_MAESTRO_SOCKET:-${TMPDIR:-/tmp}/e2e-maestro.sock}"
export E2E_MAESTRO_SOCKET

maestro_() { python3 "$E2E_DIR/maestro.py" "$E2E_MAESTRO_SOCKET" "$@"; }

# Up and able to read the screen.
maestro_ready() { maestro_ hierarchy >/dev/null 2>&1; }

maestro_start() {
  local home
  home=$(dirname "$(dirname "$(readlink -f "$(command -v maestro)")")")
  maestro_stop
  local server=("$home/lib/*" "$E2E_DIR/MaestroServer.java")
  [ -z "${E2E_MAESTRO_CLASSES:-}" ] || server=("$E2E_MAESTRO_CLASSES:$home/lib/*" MaestroServer) # compiled already
  java -cp "${server[@]}" "$E2E_SERIAL" "$E2E_MAESTRO_SOCKET" >> "$E2E_OUT/maestro-server.log" 2>&1 &
  echo $! > "$E2E_OUT/.maestro-pid"
  maestro_up() { maestro_ready || ! kill -0 "$(cat "$E2E_OUT/.maestro-pid")" 2>/dev/null; }
  wait_until 120 maestro_up && maestro_ready
}

maestro_stop() {
  [ ! -f "$E2E_OUT/.maestro-pid" ] || kill "$(cat "$E2E_OUT/.maestro-pid")" 2>/dev/null || true
  rm -f "$E2E_OUT/.maestro-pid" "$E2E_MAESTRO_SOCKET"
}

# flow <yaml> [-e K=V ...]
# Runs one Maestro flow on the emulator. The flow gets APP_ID plus the -e pairs.
# A flow that doesn't pass ends the test; its steps and screenshots land in $E2E_TEST_OUT/maestro.
flow() {
  local file=$1 started=$SECONDS out; shift
  [ -f "$file" ] || die "flow not found: $file"
  local args=("APP_ID=$APP_ID")
  while [ $# -gt 0 ]; do
    case "$1" in
      -e) [ $# -ge 2 ] || die "flow: -e needs KEY=VALUE"; args+=("$2"); shift 2 ;;
      *) die "flow: unexpected argument '$1' (use -e K=V)" ;;
    esac
  done
  mkdir -p "$E2E_TEST_OUT/maestro"
  out=$(mktemp -d "$E2E_TEST_OUT/maestro/$(basename "$file" .yaml).XXXX")
  echo "+ flow $file ${args[*]}"
  maestro_ flow "$file" "$out" "${args[@]}" || fail "flow did not pass: $(basename "$file")"
  echo "  passed in $((SECONDS - started))s"
}

# The current screen as one line per node that has text, a description or a resource id:
#   <indent>[bounds] text="..." desc="..." id="..." enabled=true checked=false selected=false
hierarchy_text() { maestro_ hierarchy; }

# screenshot <file>
screenshot() { adb_ exec-out screencap -p > "$1" 2>/dev/null || true; }

# --- logcat -------------------------------------------------------------------------------------

logcat_clear() { adb_ logcat -c >/dev/null 2>&1 || true; }
logcat_save() { adb_ logcat -d > "$1" 2>&1 || true; }

# Prints any crash or ANR that names the app, under either id (tests 8 and 23 use the real one).
# Exit 0 means there was one.
logcat_crash() {
  awk -v pkg="app.stronger" '
    /FATAL EXCEPTION/ { n = 8; buf = $0 "\n"; found = index($0, pkg) > 0; next }
    n > 0 {
      buf = buf $0 "\n"
      if (index($0, pkg)) found = 1
      n--
      if (n == 0) { if (found) { printf "%s", buf; any = 1 } buf = "" }
    }
    /ANR in / && index($0, pkg) { print; any = 1 }
    END { exit any ? 0 : 1 }
  ' "$1"
}

# --- local Worker -------------------------------------------------------------------------------

E2E_WORKER_MARKER="$E2E_OUT/.worker-ready"

worker_ready() {
  curl -fsS -H "Authorization: Bearer $E2E_SYNC_TOKEN" "$E2E_WORKER_LOCAL_URL/api/ping" >/dev/null 2>&1
}

# Starts the real Worker from cloud/ locally on port 8787 with made-up tokens and a fresh local D1
# database. Only --local: it never touches Cloudflare. The emulator reaches it at 10.0.2.2:8787.
worker_start() {
  local dir="${E2E_CLOUD_DIR:-$ROOT/cloud}"
  worker_stop
  # wrangler dev refuses to start when the assets directory is missing. Tests that need the web
  # app build it themselves (npm run build); the phone tests only need the API.
  if [ ! -f "$dir/dist/index.html" ]; then
    mkdir -p "$dir/dist"
    [ -f "$dir/dist/index.html" ] || printf '<!doctype html><title>Stronger e2e</title>\n' > "$dir/dist/index.html"
  fi
  E2E_WORKER_LOG="$E2E_TEST_OUT/worker.log"
  E2E_WORKER_STATE=$(mktemp -d "${TMPDIR:-/tmp}/stronger-worker-state.XXXXXX")
  : > "$E2E_WORKER_LOG"
  ( cd "$dir" && npx --no-install wrangler d1 migrations apply stronger --local --persist-to "$E2E_WORKER_STATE" ) >> "$E2E_WORKER_LOG" 2>&1 || {
    echo "e2e: worker migrations failed; see $E2E_WORKER_LOG" >&2
    return 1
  }
  # setsid puts wrangler in its own process group so worker_stop can take workerd down with it.
  ( cd "$dir" && exec setsid npx --no-install wrangler dev --local --ip 0.0.0.0 --port "$E2E_WORKER_PORT" \
      --persist-to "$E2E_WORKER_STATE" \
      --var "SYNC_TOKEN:$E2E_SYNC_TOKEN" --var "EDIT_TOKEN:$E2E_EDIT_TOKEN" --var "READ_TOKEN:$E2E_READ_TOKEN" ) >> "$E2E_WORKER_LOG" 2>&1 &
  E2E_WORKER_PID=$!
  if ! wait_until "${E2E_WORKER_BOOT_TIMEOUT:-90}" worker_ready; then
    echo "e2e: worker did not answer on $E2E_WORKER_LOCAL_URL; see $E2E_WORKER_LOG" >&2
    tail -40 "$E2E_WORKER_LOG" >&2 || true
    return 1
  fi
  echo "worker ready on $E2E_WORKER_LOCAL_URL (emulator: $E2E_WORKER_PHONE_URL)"
}

worker_stop() {
  if [ -n "${E2E_WORKER_PID:-}" ]; then
    kill -TERM -- -"$E2E_WORKER_PID" 2>/dev/null || kill -TERM "$E2E_WORKER_PID" 2>/dev/null || true
    wait "$E2E_WORKER_PID" 2>/dev/null || true
    E2E_WORKER_PID=""
  fi
  if [ -n "${E2E_WORKER_STATE:-}" ]; then
    rm -rf "$E2E_WORKER_STATE"
    E2E_WORKER_STATE=""
  fi
}

# api <METHOD> <path> [json]  -> prints the response body; fails on HTTP errors.
# Uses the sync (write) token unless E2E_API_TOKEN is set (e.g. to the read or edit token).
api() {
  local method=$1 path=$2 body=${3-}
  local token="${E2E_API_TOKEN:-$E2E_SYNC_TOKEN}"
  local args=(-fsS -X "$method" -H "Authorization: Bearer $token")
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' --data-binary "$body")
  fi
  curl "${args[@]}" "${E2E_WORKER_LOCAL_URL}${path}"
}

# --- waiting and expecting ----------------------------------------------------------------------

# wait_until <seconds> <command...>  -> retries the command once a second until it exits 0.
wait_until() {
  local secs=$1; shift
  local deadline=$(( $(date +%s) + secs ))
  until "$@"; do
    if [ "$(date +%s)" -ge "$deadline" ]; then
      echo "e2e: gave up after ${secs}s waiting for: $*" >&2
      return 1
    fi
    sleep 1
  done
}

# Ends the test (each test runs in its own subshell).
fail() { echo "FAIL: $*" >&2; exit 1; }

# expect_eq <actual> <expected> [what]
expect_eq() {
  [ "$1" = "$2" ] || fail "${3:-value}: expected '$2', got '$1'"
}

# expect_contains <text> <substring> [what]
expect_contains() {
  case "$1" in
    *"$2"*) return 0 ;;
    *) fail "${3:-output}: expected it to contain '$2', got: $1" ;;
  esac
}

# expect_file_contains <file> <regex> [what]
expect_file_contains() {
  [ -f "$1" ] || fail "${3:-$1}: no such file"
  grep -Eq -- "$2" "$1" || fail "${3:-$1}: nothing matches /$2/"
}

# expect_json <json> <python expression over d>  e.g. expect_json "$out" 'd["scope"] == "write"' "scope"
expect_json() {
  local json=$1 expr=$2 what=${3:-json}
  printf '%s' "$json" | python3 -c '
import json, sys
d = json.load(sys.stdin)
sys.exit(0 if ('"$expr"') else 1)
' || fail "$what: '$expr' is false for: $json"
}

# expect_screen <regex> [timeout] [what]  -> waits for text on the phone's current screen.
expect_screen() {
  local pattern=$1 timeout=${2:-20} what=${3:-screen}
  local deadline=$(( $(date +%s) + timeout )) txt
  while :; do
    txt=$(hierarchy_text 2>/dev/null || true)
    if printf '%s\n' "$txt" | grep -Eq -- "$pattern"; then return 0; fi
    if [ "$(date +%s)" -ge "$deadline" ]; then
      printf '%s\n' "$txt" | sed -n '1,40p' >&2
      fail "$what: /$pattern/ never appeared on screen (shown above)"
    fi
    sleep 1
  done
}
