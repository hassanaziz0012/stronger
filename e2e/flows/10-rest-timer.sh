# 10. Rest timer and lock-screen buttons.
# Default rest is 60 s and last time was 3 x 60 kg x 8. Tick set 1, open the notification shade:
# "Resting". +15s adds time, Skip ends the rest, "Complete set" ticks set 2 in the app, a rest left
# to run out gives "Rest over", and finishing takes the notification away.
BENCH='Bench Press \(Barbell\)'
S="$E2E_DIR/shared"

shade() { adb_ shell cmd statusbar expand-notifications; }
# Looks for a regex in the screen; waits up to $2 seconds (default 20).
screen_has() {
  local deadline=$(( $(date +%s) + ${2:-20} ))
  until hierarchy_text 2>/dev/null | grep -Eq -- "$1"; do
    [ "$(date +%s)" -lt "$deadline" ] || return 1
    sleep 1
  done
}
screen_lacks() {
  local deadline=$(( $(date +%s) + ${2:-20} ))
  while hierarchy_text 2>/dev/null | grep -Eq -- "$1"; do
    [ "$(date +%s)" -lt "$deadline" ] || return 1
    sleep 1
  done
}
# The rest countdown shown in the notification, in seconds ("00:07" -> 7).
chrono() {
  hierarchy_text 2>/dev/null | sed -n 's/.*text="\([0-9:]*\)" desc="[^"]*" id="android:id\/chronometer".*/\1/p' | head -1 |
    awk -F: 'NF==2 { print $1*60+$2 } NF==3 { print $1*3600+$2*60+$3 }'
}
# Taps a button of the open shade by its text: one screen read, then a tap at its centre
# (a Maestro run per tap takes long enough for a short rest to run out).
tap_action() {
  local xy
  xy=$(hierarchy_text 2>/dev/null | awk -v want="$1" '
    index($0, "id=\"android:id/action0\"") && index($0, "text=\"" want "\"") {
      match($0, /\[\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\]/)
      b = substr($0, RSTART + 2, RLENGTH - 4); gsub(/\]\[|,/, " ", b); split(b, a, " ")
      print int((a[1] + a[3]) / 2), int((a[2] + a[4]) / 2); exit }')
  [ -n "$xy" ] || { fail "no '$1' button in the shade"; return 1; }
  echo "tapping '$1' at $xy"
  adb_ shell input tap $xy
}
ours() { adb_ shell dumpsys notification --noredact | grep -c "NotificationRecord(.*pkg=$APP_ID " || true; }

put_seed rest-timer
flow "$S/restore-and-go-home.yaml"
flow "$S/start-empty.yaml"
flow "$S/add-exercise.yaml" -e "EXERCISE=$BENCH" -e "SEARCH=Bench Press"
flow "$S/tick-set.yaml" -e "EXERCISE=$BENCH" -e SET=1

echo "-- the shade says Resting"
shade
screen_has 'text="Resting"' 20 || fail "shade never showed Resting" || return 1

echo "-- +15s"
before=$(chrono); echo "rest left before: ${before:-?}"
[ -n "$before" ] || fail "no countdown in the notification" || return 1
tap_action '+15s' || return 1
after=$(chrono); echo "rest left after: ${after:-?}"
# Without the extra 15 s it could only have gone down in the few seconds between the two reads.
[ -n "$after" ] && [ "$after" -gt "$before" ] || { shade; sleep 1; after=$(chrono); }
[ -n "$after" ] && [ "$after" -gt "$before" ] || fail "+15s: rest went from ${before}s to ${after:-nothing}s" || return 1

echo "-- Skip"
shade
tap_action 'Skip' || return 1
screen_lacks 'text="Resting"' 20 || fail "still Resting after Skip" || return 1
screen_has 'text="Complete set"' 15 || fail "no Complete set button after Skip" || return 1

echo "-- Complete set"
tap_action 'Complete set' || return 1
adb_ shell cmd statusbar collapse
screen_has "desc=\"Mark Bench Press \(Barbell\) set 2 not done\"" 20 || fail "Complete set did not tick set 2" || return 1
# set 3 is still open
hierarchy_text | grep -q 'desc="Complete Bench Press (Barbell) set 3"' || fail "set 3 should still be open" || return 1

echo "-- Rest over"
shade
screen_has 'text="Rest over"' 60 || fail "no Rest over after the rest ran out" || return 1
adb_ shell cmd statusbar collapse

echo "-- finishing removes the notification"
[ "$(ours)" -ge 1 ] || fail "expected our notification before finishing" || return 1
flow "$S/finish-workout.yaml"
wait_until 20 test "$(ours)" = 0 || { fail "notification still posted after finishing"; adb_ shell dumpsys notification --noredact | grep "pkg=$APP_ID" ; return 1; }
