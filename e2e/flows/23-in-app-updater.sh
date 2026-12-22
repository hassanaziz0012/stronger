# 23. The in-app updater really updates.
# Runs after a release is published. The previous release finds the newest one on GitHub,
# downloads it and installs it over itself; the version changes and the data stays. Real APKs,
# nothing signed again: a release signed with the wrong key must fail here.
#
# Uses the real app id (app.stronger); run.sh refuses anything that is not an emulator.
APP_ID=app.stronger
SH="$E2E_DIR/shared"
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
# GitHub allows 60 requests an hour per address without a login, and CI machines share addresses.
# The phone goes out through this machine, so ask here (asking is free) and wait for the reset if
# the allowance is used up. The check and any retries need a few.
wait_for_github_allowance() {
  local left reset now
  read -r left reset < <(curl -sS -m 15 https://api.github.com/rate_limit | python3 -c 'import json,sys; c=json.load(sys.stdin)["resources"]["core"]; print(c["remaining"], c["reset"])' || true) || true
  now=$(date +%s)
  echo "GitHub allowance: ${left:-unknown} requests left, resets in $(( ${reset:-$now} - now ))s"
  [ -n "$left" ] && [ "$left" -lt 5 ] || return 0
  [ $(( reset - now )) -le 2400 ] || fail "GitHub's request limit is used up for this machine for another $(( (reset - now) / 60 )) minutes: run it again"
  sleep $(( reset - now + 5 ))
}
# What the phone can reach, to tell a network problem from an app one. Never fails the test.
network_from_phone() {
  local host
  for host in api.github.com github.com www.google.com; do
    echo "from the phone: $host:443 $(adb_ shell "nc -z -w 5 $host 443 && echo open || echo closed" 2>&1 | tr -s ' \r\n' ' ')"
  done
  adb_ logcat -d | grep -A25 ' Updater ' | tail -40 || true
}
restart_wifi() {
  adb_ shell svc wifi disable; sleep 3; adb_ shell svc wifi enable
  phone_online() { adb_ shell nc -z -w 5 www.google.com 443 >/dev/null 2>&1; }
  wait_until 60 phone_online || echo "still offline after restarting Wi-Fi"
}
wait_for_github_allowance
# Now and then an emulator can't connect to GitHub at all while the rest of its network works, and
# trying again in the app doesn't help. Give its network one fresh start.
if ! (flow "$SH/updater-update.yaml"); then
  network_from_phone
  restart_wifi
  network_from_phone
  wait_for_github_allowance
  flow "$SH/updater-update.yaml"
fi
wait_until 120 updated || fail "still on $(installed_version) after confirming the update to $NEW_VERSION"

grant_notifications
flow "$SH/updater-after.yaml" -e "VERSION=$(rx "$NEW_VERSION")"
adb_ shell 'rm -f /sdcard/Download/stronger-backup-*'
flow "$SH/backup-to-downloads.yaml"
check_backup base
