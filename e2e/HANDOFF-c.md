# Batch C handoff (tests 06, 07, 16, 18, 19)

Branch `e2e-batch-c`. No "seen to fail" break has been run yet and no 3x repeat runs; no `-break` branch exists.

## Status
| Test | Status | Evidence |
|---|---|---|
| 19 grand tour | passed once (run 50875427436) | not yet re-run after later edits; needs repeat=3 and a break run |
| 18 smart suggestions | passed once (run 50876738351) | needs repeat=3 and a break run (e.g. make dismiss not persist, or break nextTemplate) |
| 06 fixing old mistake | passed once (run 50877605069, shard 1) | needs repeat=3 and a break (e.g. skip recomputing records after editing a workout) |
| 07 new phone | failing (run 50877605069): "Weight unit" not visible at `backup-to-downloads.yaml` (go-to-settings after finishing the workout). The picker steps (Back up / restore) are NOT yet proven | see next steps |
| 16 pounds | failing (same run): `tapOn "Log body weight"` not found on the Body page: the FAB is an ExtendedFloatingActionButton whose text is missing from the hierarchy | tap it by position instead, e.g. `tapOn: point: "80%,92%"` (like add-exercise.yaml) |

## Next steps
1. 16: replace the FAB tap with a positional tap; check later steps (sheet "Log measurement", `200 lbs`, plate calculator `Bar 45 lbs.`, `2 × 45`, kg round trip `102.06 kg × 5`, `90.7 kg`).
2. 07: find why Settings isn't showing "Weight unit" (probably the Settings list stays scrolled, or the Profile tab didn't switch): wait on "Back up|Weight unit" or scroll up first; then iterate on the real picker (create-document UI: roots drawer, Downloads, Save), then new-phone-restored / new-phone-live. `07-new-phone.sh` pulls the backup, checks it with python, deletes the seed file, `app_clear`s.
3. Run each test with repeat=3, then do a break run per test on `e2e-batch-c-break`, then delete that branch.

## Files added
- flows: `06-fixing-old-mistake.{yaml,sh}`, `07-new-phone.{yaml,sh}`, `16-switching-to-pounds.yaml`, `18-smart-suggestions.yaml`, `19-grand-tour.{yaml,sh}`
- seeds: `ledger.py`, `suggestions.py`, `backup.py` (base history in pounds)
- shared: `backup-to-downloads.yaml`, `restore-backup.yaml`, `new-phone-restored.yaml`, `new-phone-live.yaml`, `tour-landscape.yaml`, `tour-dark.yaml`

## Edits to existing shared files
- `e2e/shared/launch.yaml`: also waits for "... isn't responding" (Pixel Launcher ANR on slow emulators) and taps "Wait". Backward compatible; this ANR failed first tests on 3 shards.
- `.github/workflows/e2e.yml`: new step "Upload the tour screenshots" (`if: always()`, `e2e-out/*/shots`) before the `cloud` job, for test 19.
- No app code changes.

## Gotchas learned
- `restore-seed.yaml` leaves Settings scrolled down; after `back` you land on the Profile tab, so tap the target tab explicitly.
- Run.sh's `set -e` doesn't stop a sourced `.sh` after a failed `flow`, so `.sh` tests use `flow ... || exit 1`.
- Home-screen lists need scrolling: a template/workout below the fold isn't in the hierarchy.
- Workflow shards: each test goes to its own emulator, so one run of 5 tests uses 5 shards.
- Local syntax check works with Maestro 2.14.0 unzipped to /tmp (the `maestro` on PATH is a different tool).

## App bugs found
None so far. Test 06 passes, so editing an old workout does recompute later records (the "105 kg gains a weight record" check passed once).
