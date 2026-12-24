# Test 04 taps Undo on a snackbar that stays for 4 s, which can be over before a slow emulator gets to
# the tap. Android's "time to take action" accessibility setting keeps it up for 20 s. Only for this
# test: it also makes heads-up notifications stay longer.
undo_reset() { adb_ shell settings delete secure accessibility_interactive_ui_timeout_ms >/dev/null 2>&1 || true; }
trap undo_reset EXIT
adb_ shell settings put secure accessibility_interactive_ui_timeout_ms 20000

flow "$E2E_DIR/flows/04-messy-workout.yaml"
