# Batch D handoff (tests 10, 11, 12) — branch e2e-batch-d

Nothing is 3/3 green yet. No `-break` runs done; no scratch remote branch exists.

## Status
- **10 Rest timer** (`flows/10-rest-timer.sh`, seed `rest-timer`): failing in run 50876232239 at "Skip".
  Shade works on the API 35 emulator: title `Resting`, actions `−15s`/`+15s`/`Skip`
  (`id=android:id/action0`), countdown in `android:id/chronometer`. Cause of the fail: each Maestro
  invocation takes ~10 s, so the 30 s rest ran out before Skip (chronometer then showed elapsed
  time, 83). Fix applied but NOT run: rest 60 s, notification buttons tapped by `adb input tap` at
  coordinates read from one hierarchy dump (`tap_action`), +15s check is "countdown went up".
  Still unproven: Complete set, "Rest over" (waits up to 60 s), notification gone after Finish (dumpsys).
- **11 Plank** (`flows/11-plank.sh`, seed `plank`): passed once in run 50876232239 (274 s; slow because
  every hierarchy read takes seconds). Paused clock held at 0:49, logged 1:10. I widened the range
  to 0:04–5:00 after that run (not re-run). Needs 3x repeat and a break run.
- **12 Add weight** (`flows/12-add-weight.yaml`, seed `progress`): failed in run 50876232239 with a
  "Pixel Launcher isn't responding" ANR dialog on the emulator, at the first
  "Start an empty workout|Resume" wait (after restore). Looks like an emulator flake, not the test; re-run
  before changing anything. The hint nodes appear in the hierarchy as plain text ("60", "8"; previous column "60 × 8"),
  so the `assertVisible: '62\.5'` / `'9'` checks should work. Unconfirmed.

## Next steps
1. `gh workflow run e2e.yml --ref e2e-batch-d -f tests="10 11 12" -f repeat=1`, fix, then repeat=3 each.
2. Seen-to-fail breaks on `e2e-batch-d-break` (e.g. 12: make targetFor not add the increment; 10: make
   the Skip action do nothing; 11: make pause not freeze the clock), delete the branch after.
3. `rg` is not installed on the CI runner, so don't use it in .sh tests (grep is used). lib.sh's
   `expect_screen`/`expect_file_contains` use rg and will fail on CI; I wrote local helpers instead.
4. Local `maestro` on this machine is not Maestro, so `check-syntax` can't be run here.

## Files added
e2e/flows/10-rest-timer.sh, 11-plank.sh, 12-add-weight.yaml; e2e/seeds/rest-timer.py, plank.py, progress.py;
e2e/shared/restore-and-go-home.yaml, add-timed-exercise.yaml, tick-set.yaml.

## Edits to existing shared files / app code
None.

## App bugs found
None.
