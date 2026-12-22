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
  [ -n "$xy" ] || fail "no '$1' button in the shade"
  echo "tapping '$1' at $xy"
  adb_ shell input tap $xy
}
ours() { adb_ shell dumpsys notification --noredact | grep -c "NotificationRecord(.*pkg=$APP_ID " || true; }

put_seed rest-timer
flow "$S/restore-and-go-home.yaml"
flow "$S/start-empty.yaml"
flow "$S/add-exercise.yaml" -e "EXERCISE=$BENCH" -e "SEARCH=Bench Press"
flow "$S/add-set.yaml" -e "EXERCISE=$BENCH" -e SET=2
flow "$S/add-set.yaml" -e "EXERCISE=$BENCH" -e SET=3
flow "$S/tick-set.yaml" -e "EXERCISE=$BENCH" -e SET=1

echo "-- the shade says Resting"
shade
screen_has 'text="Resting"' 20 || fail "shade never showed Resting"

echo "-- +15s"
before=$(chrono); read_at=$(date +%s); echo "rest left before: ${before:-?}"
[ -n "$before" ] || fail "no countdown in the notification"
tap_action '+15s'
after=$(chrono); passed=$(( $(date +%s) - read_at )); echo "rest left after: ${after:-?}, ${passed}s later"
[ -n "$after" ] || fail "+15s: the countdown is gone"
# A slow emulator can take 15 s between the two reads, so count the time that passed: the tap must
# have added about 15 s to what would be left without it.
gained=$(( after - before + passed ))
[ "$gained" -ge 9 ] && [ "$gained" -le 21 ] || fail "+15s: added ${gained}s (from ${before}s to ${after}s in ${passed}s)"

echo "-- Skip"
shade
tap_action 'Skip'
screen_lacks 'text="Resting"' 20 || fail "still Resting after Skip"
screen_has 'text="Complete set"' 15 || fail "no Complete set button after Skip"

echo "-- Complete set"
tap_action 'Complete set'
adb_ shell cmd statusbar collapse
screen_has "desc=\"Mark Bench Press \(Barbell\) set 2 not done\"" 20 || fail "Complete set did not tick set 2"
# set 3 is still open
hierarchy_text | grep -q 'desc="Complete Bench Press (Barbell) set 3"' || fail "set 3 should still be open"

echo "-- Rest over"
shade
screen_has 'text="Rest over"' 60 || fail "no Rest over after the rest ran out"
adb_ shell cmd statusbar collapse

echo "-- finishing removes the notification"
[ "$(ours)" -ge 1 ] || fail "expected our notification before finishing"
flow "$S/finish-workout.yaml"
notification_gone() { [ "$(ours)" = 0 ]; }
wait_until 20 notification_gone || fail "notification still posted after finishing"
