# 11. Timing a plank.
# Countdown 0 and grace 0 (seeded), Plank with no goal. Start the timer, pause, the time stands
# still, resume, Done: a ticked set with a plausible time and the rest timer running.
S="$E2E_DIR/shared"

screen_has() {
  local deadline=$(( $(date +%s) + ${2:-20} ))
  until hierarchy_text 2>/dev/null | grep -Eq -- "$1"; do
    [ "$(date +%s)" -lt "$deadline" ] || return 1
    sleep 1
  done
}
# The big clock of the timer toolbar: the first m:ss after its title line.
toolbar_clock() {
  hierarchy_text 2>/dev/null | awk '
    /text="(Paused · )?Plank · set 1"/ { found = 1; n = 0; next }
    found { n++ ; if (match($0, /text="[0-9]+:[0-9][0-9]"/)) { s = substr($0, RSTART + 6, RLENGTH - 7); print s; exit } if (n > 12) exit }'
}
to_secs() { awk -F: '{ print $1*60+$2 }' <<<"$1"; }

put_seed plank
flow "$S/restore-and-go-home.yaml"
flow "$S/start-empty.yaml"
flow "$S/add-timed-exercise.yaml" -e 'EXERCISE=Plank' -e 'SEARCH=Plan'

cat > "$E2E_TEST_OUT/tap.yaml" <<'Y'
appId: ${APP_ID}
---
- tapOn: ${WHAT}
Y
tap() { flow "$E2E_TEST_OUT/tap.yaml" -e "WHAT=$1"; }

echo "-- start"
tap 'Plank set 1 timer'
screen_has 'text="Plank · set 1"' 20 || fail "the timer toolbar never appeared" || return 1
# it counts up
wait_until 20 bash -c "[ \"\$($(declare -f toolbar_clock hierarchy_text >/dev/null; echo true))\" ]" >/dev/null 2>&1 || true
c1=""; for _ in $(seq 1 15); do c1=$(toolbar_clock); [ -n "$c1" ] && [ "$(to_secs "$c1")" -ge 2 ] && break; sleep 1; done
[ -n "$c1" ] || fail "no clock in the timer toolbar" || return 1
echo "running clock: $c1"

echo "-- pause"
tap 'Pause'
screen_has 'text="Paused · Plank · set 1"' 20 || fail "never showed Paused" || return 1
p1=$(toolbar_clock); echo "paused at: $p1"
# Watch it for a few real seconds: a paused clock must not move.
until_ts=$(( $(date +%s) + 4 )); while [ "$(date +%s)" -lt "$until_ts" ]; do :; done
p2=$(toolbar_clock); echo "still at: $p2"
expect_eq "$p2" "$p1" "paused clock" || return 1

echo "-- resume"
tap 'Resume'
r=""; for _ in $(seq 1 15); do r=$(toolbar_clock); [ -n "$r" ] && [ "$(to_secs "$r")" -gt "$(to_secs "$p1")" ] && break; sleep 1; done
[ "$(to_secs "$r")" -gt "$(to_secs "$p1")" ] || fail "clock did not move after resume (paused $p1, now ${r:-none})" || return 1

echo "-- done"
tap 'Done'
screen_has 'desc="Mark Plank set 1 not done"' 20 || fail "Done did not tick the set" || return 1
t=$(hierarchy_text | grep -B1 -A1 'desc="Plank set 1 time"' | sed -n 's/.*text="\([0-9]*:[0-9][0-9]\)".*/\1/p' | head -1)
echo "logged time: ${t:-none}"
[ -n "$t" ] || fail "no time on the ticked set" || { hierarchy_text; return 1; }
secs=$(to_secs "$t")
[ "$secs" -ge 4 ] && [ "$secs" -le 120 ] || fail "logged $t, expected between 0:04 and 2:00" || return 1
# the rest timer started
screen_has 'text="Skip"' 20 && screen_has 'text="\+15"' 5 || fail "rest timer is not running after Done" || return 1
