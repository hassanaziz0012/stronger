# Test 19: the tour in portrait, then rotated, then in dark mode. Screenshots go to
# $E2E_TEST_OUT/shots (uploaded by the workflow); nothing is compared.
SHOTS="$E2E_TEST_OUT/shots"
mkdir -p "$SHOTS"

# Whatever happens, leave the emulator upright and in light mode for the next test.
tour_reset() {
  adb_ shell settings put system user_rotation 0 >/dev/null 2>&1 || true
  adb_ shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
  adb_ shell cmd uimode night no >/dev/null 2>&1 || true
}
trap tour_reset EXIT

flow "$E2E_DIR/flows/19-grand-tour.yaml"

adb_ shell settings put system accelerometer_rotation 0
adb_ shell settings put system user_rotation 1
flow "$E2E_DIR/shared/tour-landscape.yaml"
adb_ shell settings put system user_rotation 0

adb_ shell cmd uimode night yes
flow "$E2E_DIR/shared/tour-dark.yaml"
tour_reset
# Maestro only writes screenshots inside its own output folder; gather them in one place.
find "$E2E_TEST_OUT/maestro" -path '*takeScreenshot*' -name '*.png' -exec cp {} "$SHOTS/" \;
ls "$SHOTS"
[ "$(ls "$SHOTS" | wc -l)" -ge 13 ] || fail "expected at least 13 screenshots, one per screen"
