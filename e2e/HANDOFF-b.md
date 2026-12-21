# Batch B handoff (tests 05, 13, 14, 15), branch e2e-batch-b

Nobody ran `repeat=3` yet and no "seen to fail" break has been done for any test.

| Test | Status | Last run |
|---|---|---|
| 05 template life | passes once (178 s) | 50877381270 |
| 13 pool workouts | passes once (94 s) | 50876250326 |
| 14 progression | passes once (same run as 13; verify with `gh run view 50876250326 --log | rg 'e2e: PASS'`) | 50876250326 |
| 15 custom exercise | failing: `tapOn: Workout` (tab) not found after the body-part filter step | 50877381270 |

## Next steps
1. 15: the bottom bar is probably hidden by the keyboard (or the list is still filtered) at the "Log it in a workout" step. Add `hideKeyboard` before the tab tap, and check the hierarchy printed by `gh run view <id> --log-failed`.
2. Run all four with `-f repeat=3`; all must be green.
3. Seen-to-fail breaks on throwaway commits, pushed to `e2e-batch-b-break` and deleted afterwards. Ideas: 05 update-template ignores sets; 13 pool draw returns one fewer; 14 withStartGoals does nothing; 15 archiveExercise deletes the history names.

## Lessons (hierarchy facts)
- Maestro `pressBack` is invalid; the command is `back`.
- Compose FilterChips expose NO selected/checked state, so the guessed Cable/Chest is asserted through the list line "Chest · Cable".
- A search box's typed text collides with an exact-name tap (typing "Push Up" then tapping 'Push Up' hits the field). Search a shorter word ("Push").
- The rest timer raised by a tick covers the bottom of the screen: type and tick the lower exercise first.

## Files added
`e2e/flows/05-template-life.yaml`, `13-pool-workouts.yaml`, `14-progression.yaml`, `15-custom-exercise.yaml`, `e2e/seeds/pool.py`, `e2e/shared/add-exercise-below.yaml`, `add-exercise-live.yaml`, `log-reps.yaml`.

## Edits to existing shared files or app code
None.

## App bugs found
None so far.
