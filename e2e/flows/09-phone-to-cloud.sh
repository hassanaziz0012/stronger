# 9. Phone to cloud and back.
# A workout logged on the phone reaches the server, a change made on the server reaches the phone,
# and a workout deleted on the phone goes from the server. Runs the real Worker locally; the
# phone reaches it at 10.0.2.2:8787 with made-up tokens.
#
# 1. Seed one earlier bench session (60 x 5), connect in Settings > Cloud sync.
# 2. Finish "Cloud workout" with one set of bench, 70 x 5: it earns trophies. /api/workouts returns it.
# 3. Change that set to 50 x 5 through /api/edit. "Sync now": the phone shows 50 kg x 5 and the
#    trophy is gone (60 x 5 is the best again), and the server's copy loses the trophy too.
# 4. Delete the workout on the phone: it goes from the server.
source "$E2E_DIR/lib-cloud.sh"
trap 'worker_stop' EXIT
SH="$E2E_DIR/shared"
NAME="Cloud workout"

in_detail_no_trophy() {
  local t; t=$(hierarchy_text 2>/dev/null) || return 1
  printf '%s' "$t" | grep -qF '50 kg × 5' && ! printf '%s' "$t" | grep -qF 'Record:'
}
in_detail_trophy() {
  local t; t=$(hierarchy_text 2>/dev/null) || return 1
  printf '%s' "$t" | grep -qF '70 kg × 5' && printf '%s' "$t" | grep -qF 'Record:'
}
server_has() { [ "$(server_sets "$NAME")" = "$1" ]; }
server_has_trophy() { [ "$(server_set_pr "$NAME")" != 0 ]; }
server_no_trophy() { [ "$(server_set_pr "$NAME")" = 0 ]; }
server_count_is() { [ "$(server_count "$1")" = "$2" ]; }

worker_start || exit 1
load_seed cloud_small

# 1. Connect.
flow "$SH/cloud-connect.yaml" -e SERVER_URL="$E2E_WORKER_PHONE_URL" -e SYNC_TOKEN="$E2E_SYNC_TOKEN"
wait_until 60 server_count_is 'Earlier bench' 1 || fail "the seeded workout never reached the server"

# 2. A workout from the phone reaches the server.
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/tab.yaml" -e TAB=Workout
flow "$SH/cloud-log-bench.yaml" -e WORKOUT_NAME="$NAME" -e WEIGHT=70 -e REPS=5
flow "$SH/done.yaml"
wait_until 90 server_has "70 x 5" || fail "the workout never reached the server; it has: $(server_sets "$NAME")"
expect_eq "$(server_count "$NAME")" 1 "copies of the workout on the server"
wait_until 30 server_has_trophy || fail "the server's copy has no trophy (pr_mask $(server_set_pr "$NAME"))"

# 3. A change from the cloud reaches the phone, with the trophies corrected.
SET_ID=$(server_set_id "$NAME")
edit_set_weight "$SET_ID" 50 >/dev/null
expect_eq "$(server_sets "$NAME")" "50 x 5" "the edit on the server"
flow "$SH/cloud-open-screen.yaml"
flow "$SH/cloud-sync-now.yaml"
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/cloud-open-workout.yaml" -e WORKOUT_NAME="$NAME" -e SET_TEXT='50 kg × 5'
wait_until 60 in_detail_no_trophy || { hierarchy_text >&2; fail "the phone still shows a trophy (or not 50 kg x 5) after the cloud edit"; }
wait_until 90 server_no_trophy || fail "the phone never sent the corrected trophy back (server pr_mask $(server_set_pr "$NAME"))"
expect_eq "$(server_sets "$NAME")" "50 x 5" "the server's set after the phone synced"

# 4. Delete on the phone: gone from the server.
flow "$SH/cloud-delete-open-workout.yaml"
wait_until 90 server_count_is "$NAME" 0 || fail "the deleted workout is still on the server"
expect_eq "$(server_count 'Earlier bench')" 1 "the other workout on the server"
