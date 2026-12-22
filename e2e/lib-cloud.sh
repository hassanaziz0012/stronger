#!/usr/bin/env bash
# Helpers for the tests that run the real Worker (9, 20, 25). Source it after lib.sh.
# Adds a failure-injecting proxy (e2e/proxy.py) between the phone and the local Worker.

E2E_PROXY_PORT="${E2E_PROXY_PORT:-8788}"
E2E_PROXY_LOCAL_URL="http://127.0.0.1:${E2E_PROXY_PORT}"
E2E_PROXY_PHONE_URL="http://10.0.2.2:${E2E_PROXY_PORT}"

proxy_ready() { curl -fsS "$E2E_PROXY_LOCAL_URL/__proxy/stats" >/dev/null 2>&1; }

# proxy_start: needs the Worker already running.
proxy_start() {
  proxy_stop
  setsid python3 "$E2E_DIR/proxy.py" --listen "$E2E_PROXY_PORT" --upstream "$E2E_WORKER_LOCAL_URL" \
    >> "$E2E_TEST_OUT/proxy.log" 2>&1 &
  E2E_PROXY_PID=$!
  wait_until 20 proxy_ready || { echo "e2e: proxy did not start" >&2; return 1; }
}

proxy_stop() {
  if [ -n "${E2E_PROXY_PID:-}" ]; then
    kill -TERM -- -"$E2E_PROXY_PID" 2>/dev/null || kill -TERM "$E2E_PROXY_PID" 2>/dev/null || true
    wait "$E2E_PROXY_PID" 2>/dev/null || true
    E2E_PROXY_PID=""
  fi
}

# proxy_mode pass|before|after [count]
proxy_mode() {
  curl -fsS -X POST "$E2E_PROXY_LOCAL_URL/__proxy/mode?value=$1${2:+&count=$2}" >/dev/null
  echo "proxy: $1 ${2:+(x$2)}"
}

# proxy_stat <key> -> sync_posts | failed | passed | mode
proxy_stat() { curl -fsS "$E2E_PROXY_LOCAL_URL/__proxy/stats" | python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }

# jq-less JSON: json_eval <json> <python expression over d> prints the result.
json_eval() { printf '%s' "$1" | python3 -c 'import json,sys; d=json.load(sys.stdin); print('"$2"')'; }

# The server's workouts, newest first: {"workouts": [...], "sets": [...]}.
server_workouts() { E2E_API_TOKEN="$E2E_READ_TOKEN" api GET '/api/workouts?limit=100'; }

# server_count <workout name> -> how many workouts with that name the server holds.
server_count() { json_eval "$(server_workouts)" "sum(1 for w in d['workouts'] if w['name'] == '$1')"; }

# server_sets <workout name> -> "weight x reps" of its sets, comma separated, in order (empty if none).
server_sets() {
  json_eval "$(server_workouts)" "','.join('%g x %d' % (s['weight_kg'], s['reps']) for w in d['workouts'] if w['name'] == '$1' for s in d['sets'] if s['workout_id'] == w['id'])"
}

# server_set_id <workout name> -> id of its first set.
server_set_id() {
  json_eval "$(server_workouts)" "next(s['id'] for w in d['workouts'] if w['name'] == '$1' for s in d['sets'] if s['workout_id'] == w['id'])"
}

# server_set_pr <workout name> -> pr_mask of its first set.
server_set_pr() {
  json_eval "$(server_workouts)" "next(s['pr_mask'] for w in d['workouts'] if w['name'] == '$1' for s in d['sets'] if s['workout_id'] == w['id'])"
}

# edit_set_weight <set id> <kg>: changes a set from the cloud, as Claude would (edit token).
edit_set_weight() {
  E2E_API_TOKEN="$E2E_EDIT_TOKEN" api POST /api/edit "{\"note\":\"e2e edit\",\"upserts\":{\"sets\":[{\"id\":$1,\"weight_kg\":$2}]}}"
}

# on_screen <regex>: true when the phone's current screen has it.
on_screen() { hierarchy_text 2>/dev/null | grep -Eq -- "$1"; }

# run.sh calls each test inside `run_one ... || ...`, which turns `set -e` off for the whole test.
# So a failing step would be ignored. Make failures stop the test explicitly.
fail() { echo "FAIL: $*" >&2; exit 1; }
eval "$(declare -f flow | sed '1s/^flow /flow_raw /')"
flow() { flow_raw "$@" || { echo "FAIL: flow did not pass: $*" >&2; exit 1; }; }
