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
app_start() { adb_ shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true; }

# --- seeds --------------------------------------------------------------------------------------

# Generates the seed scenario with e2e/seed.py and puts it where restore-seed.yaml looks for it.
put_seed() {
  local scenario=$1 tmp
  tmp=$(mktemp -d)
  python3 "$E2E_DIR/seed.py" "$scenario" -o "$tmp/seed.json" >/dev/null || { rm -rf "$tmp"; die "seed.py $scenario failed"; }
  adb_ shell rm -f "$SEED_DEVICE_PATH" >/dev/null 2>&1 || true
  adb_ push "$tmp/seed.json" "$SEED_DEVICE_PATH" >/dev/null || { rm -rf "$tmp"; die "push of $SEED_DEVICE_PATH failed"; }
  rm -rf "$tmp"
}

# --- maestro ------------------------------------------------------------------------------------

# flow <yaml> [-e K=V ...]
# Runs one Maestro flow on the emulator. The flow gets APP_ID plus the -e pairs.
# A flow that doesn't pass ends the test; its debug output and JUnit report land in $E2E_TEST_OUT.
flow() {
  local file=$1; shift
  [ -f "$file" ] || die "flow not found: $file"
  local args=(-e "APP_ID=$APP_ID")
  while [ $# -gt 0 ]; do
    case "$1" in
      -e) [ $# -ge 2 ] || die "flow: -e needs KEY=VALUE"; args+=(-e "$2"); shift 2 ;;
      *) die "flow: unexpected argument '$1' (use -e K=V)" ;;
    esac
  done
  mkdir -p "$E2E_TEST_OUT/maestro"
  echo "+ maestro test $file ${args[*]}"
  maestro test --device "$E2E_SERIAL" --no-ansi --flatten-debug-output \
    --debug-output "$E2E_TEST_OUT/maestro" \
    --format JUNIT --output "$E2E_TEST_OUT/maestro-junit.xml" \
    "${args[@]}" "$file" || fail "flow did not pass: $(basename "$file")"
}

# The current screen as one line per node that has text, a description or a resource id:
#   <indent>[bounds] text="..." desc="..." id="..." enabled=true checked=false selected=false
# Reads `maestro hierarchy` (a JSON tree). If it cannot be parsed, prints it raw.
hierarchy_text() {
  maestro --device "$E2E_SERIAL" --no-ansi hierarchy 2>/dev/null | python3 -c '
import json, sys
raw = sys.stdin.read()

def parse(text):
    dec = json.JSONDecoder()
    roots = []
    i = 0
    while True:
        j = text.find("{", i)
        if j < 0:
            break
        try:
            obj, end = dec.raw_decode(text, j)
        except ValueError:
            i = j + 1
            continue
        if isinstance(obj, dict) and ("attributes" in obj or "children" in obj):
            roots.append(obj)
            i = end
        else:
            i = j + 1
    return roots

def flag(node, attrs, key):
    v = node.get(key)
    if v is None:
        v = attrs.get(key)
    if isinstance(v, str):
        v = v.lower() == "true"
    return str(bool(v)).lower() if v is not None else "false"

def walk(node, depth, out):
    a = node.get("attributes") or {}
    text = a.get("text") or ""
    desc = a.get("content-desc") or a.get("accessibilityText") or ""
    rid = a.get("resource-id") or ""
    if text or desc or rid:
        out.append(
            "  " * depth + "[" + (a.get("bounds") or "?") + "]"
            + " text=" + json.dumps(text, ensure_ascii=False)
            + " desc=" + json.dumps(desc, ensure_ascii=False)
            + " id=" + json.dumps(rid, ensure_ascii=False)
            + " enabled=" + flag(node, a, "enabled")
            + " checked=" + flag(node, a, "checked")
            + " selected=" + flag(node, a, "selected")
        )
    for c in node.get("children") or []:
        walk(c, depth + 1, out)

roots = parse(raw)
if not roots:
    sys.stdout.write(raw[:20000])
    sys.exit(0)
out = []
for r in roots:
    walk(r, 0, out)
print("\n".join(out))
'
}

# screenshot <file>
screenshot() { adb_ exec-out screencap -p > "$1" 2>/dev/null || true; }

# --- logcat -------------------------------------------------------------------------------------

logcat_clear() { adb_ logcat -c >/dev/null 2>&1 || true; }
logcat_save() { adb_ logcat -d > "$1" 2>&1 || true; }

# Prints any crash or ANR that names the app. Exit 0 means there was one.
logcat_crash() {
  awk -v pkg="$APP_ID" '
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
