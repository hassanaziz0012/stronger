# Batch A handoff (tests 02, 03, 04, 17)

Branch `e2e-batch-a`, worktree `../stronger-e2e-a`. No `-break` branches were created.
Nothing is green yet; no 3x repeat or seen-to-fail run has been done.

## Files added
- `e2e/flows/02-beating-last-time.yaml`, `03-app-killed-mid-workout.yaml`, `04-messy-workout.yaml`, `17-did-you-mean.yaml`
- `e2e/seeds/beat-last-time.py` (bench 95x5 x2, then 100x5 x2), `e2e/seeds/typo-guard.py` (overhead press best 20 kg)
- Shared files / app code edited: none.

## Status (last pushed runs: 50874548694, 50875761434, 50876806014 (partial))
Latest fixes below are committed but NOT yet run.
- 02: restore-seed works on CI. Run 3 got through Previous "100 x 5" and ticking set 1 (auto-fill ok), then failed tapping set 2 weight: the live workout only creates ONE set (previous-set count is 1, not 2). Fix added (tap "Add set" first). Untested. Still to verify: Finished screen "New records!", History detail "102.5 kg x 5"/"100 kg x 5", Exercises > Records "Max weight" / "102.5 kg".
- 03: run 1 died with the emulator going offline (infra flake); run 2 hit the picker issue below; never got past adding the exercise. Untested after that: per-exercise rest 5:00 chip, kill/relaunch/Resume, set 3 values (47.5/11) kept, rest not restarted, History "1 workout".
- 04: run 3 passed add/delete+Undo/replace/Move down/superset/note and the first tick; failed on `notVisible "Skip"` because "Skip" also matches the effort picker's Skip button (desc). Fix: use `\+15` (rest toolbar only) and reordered so Squat is ticked last (no Skip tap). Untested. Still to verify: final detail order (Bench, Press, Squat), note, 60/40/100 kg sets, no "90 kg x 5", no Deadlift, Edit workout shows "Superset".
- 17: run 3 not seen (shard didn't finish); earlier runs failed on setup only. Untested: "Is this set right?" after 225, "Fix them", edit to 22.5, no dialog second time, "New records!", detail "22.5 kg x 8". Note: editing a ticked cell via tap+inputText relies on focus selecting all.

## Lessons (useful to other batches)
- Picker search: if the search text equals the exercise's full name, `tapOn` the name hits the search field, not the row. Search a partial name, e.g. `Bench Press (Barbel`. The picker list is not scrolled to the exercise for short queries like "Squat".
- After `restore-seed.yaml` you are on Settings (no tab bar): tap `Back` before `tab.yaml`.
- "Skip" appears twice (rest toolbar text, effort picker desc); use `\+15` / `−15` for the rest toolbar.
- A live workout starts an exercise with as many sets as last time had *in the stored previous list* (1 here), so add sets explicitly.
- Flakes seen: emulator "device offline" mid-flow (run 1, 03) and a "Pixel Launcher isn't responding" ANR dialog covering the app at launch (run 2, 02). `shared/launch.yaml` could dismiss it (tap "Wait") but that is a shared file.
- Local `maestro` on this machine is not Maestro; `maestro check-syntax` can't be run locally.

## Next steps
1. `gh workflow run e2e.yml --ref e2e-batch-a -f tests="02 03 04 17" -f repeat=1`, fix, repeat; then `repeat=3` per test.
2. Seen-to-fail breaks on `e2e-batch-a-break` (e.g. 02: make Previous column show wrong set; 03: stop mirroring session file / drop unticked sets; 04: make removeSet undo not restore; 17: raise suspicious-set ratio), then delete the remote branch.
## App bugs found
None so far.
