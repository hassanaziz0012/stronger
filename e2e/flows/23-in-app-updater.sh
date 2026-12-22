# 23. The in-app updater really updates.
# Runs after a release is published. The previous release finds the newest one on GitHub,
# downloads it and installs it over itself; the version changes and the data stays. Real APKs,
# nothing signed again: a release signed with the wrong key must fail here.
#
# Uses the real app id (app.stronger); run.sh refuses anything that is not an emulator.
APP_ID=app.stronger
SH="$E2E_DIR/shared"
trap 'adb_ uninstall app.stronger >/dev/null 2>&1 || true' EXIT
installed_version() { adb_ shell dumpsys package "$APP_ID" | tr -d '\r' | sed -n 's/^ *versionName=//p' | head -1; }
updated() { [ "$(installed_version)" = "$NEW_VERSION" ]; }

NEW_VERSION=$(release_tag latest); NEW_VERSION=${NEW_VERSION#v}
download_release previous "$E2E_TEST_OUT/apks"
fresh_app "$(ls "$E2E_TEST_OUT"/apks/*.apk)"
OLD_VERSION=$(installed_version)
echo "updating $OLD_VERSION to $NEW_VERSION from inside the app"
[ "$OLD_VERSION" != "$NEW_VERSION" ] || fail "the previous release is already $NEW_VERSION"

# "Allow from this source", which Android would otherwise ask for on a settings screen.
adb_ shell appops set "$APP_ID" REQUEST_INSTALL_PACKAGES allow
put_seed base
flow "$SH/updater-update.yaml"
wait_until 120 updated || fail "still on $(installed_version) after confirming the update to $NEW_VERSION"

grant_notifications
flow "$SH/updater-after.yaml" -e "VERSION=$(rx "$NEW_VERSION")"
adb_ shell 'rm -f /sdcard/Download/stronger-backup-*'
flow "$SH/backup-to-downloads.yaml"
check_backup base
