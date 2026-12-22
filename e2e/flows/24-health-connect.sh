# 24. Health Connect.
# A finished workout and a weigh-in show up in Android's own Health Connect screens, and a deleted
# workout goes from them. Leans on system screens that can change without warning, so it runs
# nightly and never blocks a merge.
SH="$E2E_DIR/shared"
NAME="Health day"

# Opens Health Connect at its home screen, from scratch each time.
open_health_connect() {
  adb_ shell am start -W --activity-clear-task -a android.health.connect.action.HEALTH_HOME_SETTINGS >/dev/null || fail "Health Connect doesn't open"
}

# Not launch.yaml: Maestro's launchApp grants every permission, and Health Connect would never ask.
app_start
flow "$SH/health-connect-allow.yaml"
flow "$SH/health-log.yaml" -e "WORKOUT_NAME=$NAME" -e WEIGHT=82.5

open_health_connect
flow "$SH/health-see-exercise.yaml" -e "EXPECT=.*$NAME.*"
open_health_connect
flow "$SH/health-see-weight.yaml" -e 'EXPECT=(82\.5 (kg|kilograms)|181\.9 (lb|lbs|pounds)).*'

flow "$SH/launch.yaml"
flow "$SH/cloud-open-workout.yaml" -e "WORKOUT_NAME=$NAME" -e 'SET_TEXT=60 kg × 8'
flow "$SH/cloud-delete-open-workout.yaml"
open_health_connect
flow "$SH/health-no-exercise.yaml" -e "GONE=.*$NAME.*"
