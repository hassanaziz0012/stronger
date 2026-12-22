# Test 07: back up, wipe the app, restore. Part one (07-new-phone.yaml) ends with the backup saved
# in Downloads; the app is then cleared and the backup alone has to bring everything back.
adb_ shell 'rm -f /sdcard/Download/stronger-backup-*'
flow "$E2E_DIR/flows/07-new-phone.yaml"

mkdir -p "$E2E_TEST_OUT/backup"
BACKUP_NAME=$(adb_ shell ls /sdcard/Download | tr -d '\r' | grep '^stronger-backup-.*\.json$' | head -1 || true)
[ -n "$BACKUP_NAME" ] || fail "no stronger-backup-*.json in /sdcard/Download after Back up"
adb_ pull "/sdcard/Download/$BACKUP_NAME" "$E2E_TEST_OUT/backup/backup.json" >/dev/null

# What the file holds: the seed's workouts plus the one logged here, and the seed's templates.
RESTORED=$(python3 - "$E2E_TEST_OUT/backup/backup.json" "$E2E_TEST_OUT/backup/seed.json" "$E2E_DIR" <<'PY'
import json, subprocess, sys
backup = json.load(open(sys.argv[1]))
subprocess.run(["python3", sys.argv[3] + "/seed.py", "backup", "-o", sys.argv[2]], check=True, capture_output=True)
seed = json.load(open(sys.argv[2]))
assert len(backup["workouts"]) == len(seed["workouts"]) + 1, "backup should hold the seed's workouts plus one"
assert len(backup["templates"]) == len(seed["templates"]) == 3
assert len(backup["exercises"]) == len(seed["exercises"])
assert backup["settings"]["unit"] == "LB", backup["settings"]["unit"]
assert any(w["name"] == "Backup test" for w in backup["workouts"]), "the new workout is not in the backup"
w, t, e = len(backup["workouts"]), len(backup["templates"]), len(backup["exercises"])
print(f"{w} workouts, {t} templates and {e} exercises are back.")
PY
)
echo "expecting: $RESTORED"

# Only the backup is left to restore from, then the app is wiped like a new phone.
adb_ shell rm -f "$SEED_DEVICE_PATH"
app_clear

flow "$E2E_DIR/shared/new-phone-restored.yaml" -e "RESTORED=$RESTORED"
flow "$E2E_DIR/shared/new-phone-live.yaml"
