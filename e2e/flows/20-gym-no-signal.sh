# 20. Gym with no signal (part 1 of 2; part 2 is 25-gym-no-signal-cloud-edit.sh).
# The server fails a sync after receiving it, then comes back. Nothing is lost or doubled.
#
# A tiny proxy (e2e/proxy.py) sits in front of the local Worker. After connecting and a first good
# sync, it is told to answer 503 to POST /api/sync *after* the Worker has stored the data (the
# response is lost, the worst case for a duplicate). The phone finishes "Gym workout" (bench 70 x 5).
# Expect: the app shows "Server error (503)", the workout is safe in History. Then the proxy
# recovers; the phone's retry succeeds and the server holds exactly one copy.
source "$E2E_DIR/lib-cloud.sh"
trap 'proxy_stop; worker_stop' EXIT
SH="$E2E_DIR/shared"
NAME="Gym workout"

server_count_is() { [ "$(server_count "$1")" = "$2" ]; }
sync_failed() { [ "$(proxy_stat failed)" -ge 1 ]; }

worker_start || exit 1
proxy_start || exit 1
load_seed cloud_small

flow "$SH/cloud-connect.yaml" -e SERVER_URL="$E2E_PROXY_PHONE_URL" -e SYNC_TOKEN="$E2E_SYNC_TOKEN"
wait_until 60 server_count_is 'Earlier bench' 1 || fail "the first sync never reached the server"

# No signal.
proxy_mode after
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/tab.yaml" -e TAB=Workout
flow "$SH/cloud-log-bench.yaml" -e WORKOUT_NAME="$NAME" -e WEIGHT=70 -e REPS=5
flow "$SH/done.yaml"
wait_until 60 sync_failed || fail "the phone never tried to upload the finished workout"

# The app says so, and the workout is safe on the phone.
flow "$SH/cloud-open-screen.yaml"
flow "$SH/cloud-assert-status.yaml" -e STATUS='Server error \(503\).*'
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/cloud-open-workout.yaml" -e WORKOUT_NAME="$NAME" -e SET_TEXT='70 kg × 5'

# Signal is back: the phone's retry goes through and nothing is doubled.
proxy_mode pass
flow "$SH/cloud-leave-detail.yaml"
flow "$SH/tab.yaml" -e TAB=Profile
flow "$SH/cloud-open-screen.yaml"
flow "$SH/cloud-assert-status.yaml" -e STATUS='Synced just now'
expect_eq "$(server_count "$NAME")" 1 "copies of the workout on the server"
expect_eq "$(server_sets "$NAME")" "70 x 5" "the workout's sets on the server"
expect_eq "$(server_count 'Earlier bench')" 1 "copies of the earlier workout on the server"
expect_eq "$(json_eval "$(server_workouts)" "len(d['workouts'])")" 2 "workouts on the server"
echo "proxy saw $(proxy_stat sync_posts) sync posts, $(proxy_stat failed) failed"
