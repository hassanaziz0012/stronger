# 25. Gym with no signal, part 2 of 2 (the second half of test 20 in the plan).
# A cloud edit arrives just before an upload fails. After the connection comes back, the trophies
# must match the edit.
#
# EXPECTED RED TODAY: CloudSync.sync() only runs the trophy recompute (onPulled) when the whole
# sync succeeds. The failed sync applied the edit and moved the "pulled" marker on, so the next
# sync pulls nothing and the recompute never happens. The set keeps a trophy it no longer earns.
# This test asserts the correct behaviour; do not weaken it.
#
# Steps: log "Gym workout" (bench 70 x 5, a trophy over the seeded 60 x 5), let it reach the server.
# The proxy starts refusing syncs. Through /api/edit the set becomes 50 x 5 (no longer a record).
# "Sync now": the phone pulls the edit, the upload fails. The phone shows 50 kg x 5 but, once the
# proxy recovers and the next sync succeeds, it must show no trophy.
source "$E2E_DIR/lib-cloud.sh"
trap 'proxy_stop; worker_stop' EXIT
SH="$E2E_DIR/shared"
NAME="Gym workout"

server_count_is() { [ "$(server_count "$1")" = "$2" ]; }
server_has() { [ "$(server_sets "$NAME")" = "$1" ]; }
sync_failed() { [ "$(proxy_stat failed)" -ge 1 ]; }
detail_no_trophy() {
  local t; t=$(hierarchy_text 2>/dev/null) || return 1
  printf '%s' "$t" | grep -qF '50 kg × 5' && ! printf '%s' "$t" | grep -qF 'Record:'
}

worker_start || exit 1
proxy_start || exit 1
put_seed cloud_small

flow "$SH/cloud-connect.yaml" -e SERVER_URL="$E2E_PROXY_PHONE_URL" -e SYNC_TOKEN="$E2E_SYNC_TOKEN"
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/tab.yaml" -e TAB=Workout
flow "$SH/cloud-log-bench.yaml" -e WORKOUT_NAME="$NAME" -e WEIGHT=70 -e REPS=5
flow "$SH/done.yaml"
wait_until 90 server_has "70 x 5" || fail "the workout never reached the server"
[ "$(server_set_pr "$NAME")" != 0 ] || fail "the set has no trophy on the server before the edit"

# The connection drops, then the edit lands, then the phone syncs.
proxy_mode before
edit_set_weight "$(server_set_id "$NAME")" 50 >/dev/null
flow "$SH/cloud-open-screen.yaml"
flow "$SH/cloud-sync-now.yaml"
flow "$SH/cloud-assert-status.yaml" -e STATUS='Server error \(503\).*'
wait_until 30 sync_failed || fail "the proxy never refused a sync"

# The edit itself is kept on the phone.
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/cloud-open-workout.yaml" -e WORKOUT_NAME="$NAME" -e SET_TEXT='50 kg × 5'

# The connection comes back and the next sync succeeds.
proxy_mode pass
flow "$SH/cloud-leave-detail.yaml"
flow "$SH/tab.yaml" -e TAB=Profile
flow "$SH/cloud-open-screen.yaml"
flow "$SH/cloud-assert-status.yaml" -e STATUS='Synced just now'
flow "$SH/cloud-leave-screen.yaml"
flow "$SH/cloud-open-workout.yaml" -e WORKOUT_NAME="$NAME" -e SET_TEXT='50 kg × 5'

# Now the trophies must match the edit: 50 x 5 doesn't beat the earlier 60 x 5.
wait_until 30 detail_no_trophy || { hierarchy_text >&2; fail "after the edit and the recovered sync, the set still shows a trophy it no longer earns"; }
