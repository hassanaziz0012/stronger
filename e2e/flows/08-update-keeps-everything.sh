# 8. Updating the app keeps everything.
# The last released version is installed and used, then this build goes on top of it.
#
# Uses the real app id (app.stronger), which is fine only because run.sh refuses anything that is
# not an emulator. The published APK is signed with the real key, which CI doesn't have here, so
# both APKs are signed again with one throwaway key.
#
# 1. Latest GitHub release: restore eight weeks of history, start "Mid-update" and tick a set.
# 2. `adb install -r` this build over it.
# 3. The live workout resumes with its ticked set and can be finished, a new workout works, and a
#    backup made by the new build still holds every seeded workout, template and exercise.
APP_ID=app.stronger
SH="$E2E_DIR/shared"
NEW_APK="${E2E_RELEASE_APK:-$ROOT/app/build/outputs/apk/release/app-release.apk}"
[ -f "$NEW_APK" ] || fail "no release APK at $NEW_APK (./gradlew assembleRelease)"
trap 'adb_ uninstall app.stronger >/dev/null 2>&1 || true' EXIT

WORK="$E2E_TEST_OUT/apks"
download_release latest "$WORK/old"
OLD_VERSION=$(basename "$WORK"/old/*.apk .apk)
echo "updating $OLD_VERSION to this build"
resign_apks "$WORK" "$WORK"/old/*.apk "$NEW_APK"

fresh_app "$WORK/signed-1.apk"
put_seed base
flow "$SH/update-before.yaml"

adb_ install -r "$WORK/signed-2.apk" >/dev/null || fail "this build doesn't install over $OLD_VERSION"
grant_notifications
flow "$SH/update-after.yaml"

adb_ shell 'rm -f /sdcard/Download/stronger-backup-*'
flow "$SH/backup-to-downloads.yaml"
check_backup base "Mid-update" "After update"
