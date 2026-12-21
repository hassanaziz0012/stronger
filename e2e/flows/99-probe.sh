put_seed rest-timer
flow "$E2E_DIR/shared/restore-and-go-home.yaml"
flow "$E2E_DIR/shared/start-empty.yaml"
flow "$E2E_DIR/shared/add-exercise.yaml" -e EXERCISE='Bench Press \(Barbell\)' -e SEARCH="Bench Press"
echo "=== after add"; hierarchy_text
cat > "$E2E_TEST_OUT/tick.yaml" <<'Y'
appId: ${APP_ID}
---
- tapOn: 'Complete Bench Press \(Barbell\) set 1'
- extendedWaitUntil:
    visible: 'Mark Bench Press \(Barbell\) set 1 not done'
Y
flow "$E2E_TEST_OUT/tick.yaml" || true
echo "=== after tick"; hierarchy_text
adb_ shell cmd statusbar expand-notifications
sleep 2
echo "=== shade"; hierarchy_text
adb_ shell dumpsys notification --noredact | rg -A25 "pkg=app.stronger.e2e" | head -80
adb_ shell cmd statusbar collapse
cat > "$E2E_TEST_OUT/plank.yaml" <<'Y'
appId: ${APP_ID}
---
- tapOn: "Finish"
- extendedWaitUntil:
    visible: 'Finish workout\?|Nothing logged yet'
- tapOn: "Back"
Y
fail "probe done (intentional)"
