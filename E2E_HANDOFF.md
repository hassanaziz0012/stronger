# E2E handoff (2026-12-22, from the laptop)

Everything is on the branch `e2e-batches`, pushed. Nothing is merged to `master` yet and there is no PR. It replaces `e2e-batch-a` to `-f` (all merged into it). No local work is running.

How to run and write tests: [e2e/README.md](e2e/README.md). The plan: [E2E_tests.md](E2E_tests.md); its status line and "all four fixed" are written as if this branch were merged.

## Where it stands
All the tests are written, 01-20 and 21-25, and **every one has passed on GitHub at least once**. (25 is the second half of plan test 20.)

| Passed in run | Tests |
|---|---|
| 50984989738 | 02 03 04 05 06 08 09 10 11 12 13 15 17 18 20 25 |
| 50988267056 | 14 |
| 50991668948 | 07 24 |
| 50992784121 | 16 19 |
| 50982747258 | 23 |
| before this session | 01, 21, 22 (3 times in a row each) |

Not done: 02-20 and 23-25 have not passed 3 times in a row, and there has been no single run with everything green. Later fixes touched shared flows (`go-to-settings.yaml`, `add-exercise-live.yaml`), so older passes need the full re-run anyway.

## Seen to fail (deliberate breaks)
- `e2e-break2`, run 50991800151, finished: **01** red (its set count was missing) and **23** red (version unchanged), both for the right reason.
- `e2e-break`, run **50991788082**, still running at handoff: one app bug per test for 02-20 and 24. Each must be red *for its own reason*. `git show origin/e2e-break` has the breaks. The `unit` job is red there on purpose or by side effect; ignore it.
  - 02 Records shows the lowest weight. 03 and 08 the live workout isn't reloaded. 04 Undo does nothing. 05 the template isn't saved. 06 no trophy recompute after an edit. 07 the backup leaves out progressions. 09 no trophy recompute after a pull. 10 Skip does nothing. 11 Pause does nothing. 12 no weight added. 13 draws one too few. 14 "Start at" ignored. 15 Delete exercise does nothing. 16 weights rounded to whole kg. 17 typo check off. 18 dismissal not saved. 19 About crashes. 20 sync error hidden. 24 workouts not written to Health Connect.
  - The kg rounding for 16 also affects other tests that type decimals (12, 17), so check those stopped at their own break.
- 25 was seen red before the sync fix (run 50874641564). 21 and 22 were done earlier.

## App changes on this branch
- `CloudSync.kt`: trophies and Health Connect are updated right after a cloud pull, before the upload, so a failed upload can't skip it (audit problem 1). Unit test in `TwoWaySyncTest`; test 25 covers it.
- `Charts.kt`: a vertical swipe that starts on a line chart now scrolls the page. The chart used to swallow every drag. Found by test 16. Not checked on the Pixel (no phone was connected).

## Other changes
- `run.sh`/`lib.sh`: a failed step now ends a `.sh` test. Before, it could be ignored and the test still passed.
- `e2e.yml`: new `unit` job, `npm test` in `cloud`, also builds the release APK (test 08), nightly schedule for test 24.
- `ship.sh` waits for the PR's E2E run, `release.sh --publish` waits for the commit's run (`--no-e2e` skips), `release.yml` runs the tests first and test 23 afterwards. **None of these four paths has been run yet**; only `bash -n` was done on the scripts.
- `cloud/test/edit.test.ts`: fixed a clock race that failed at random.

## Next steps
1. Read run 50991788082 and settle any test that wasn't red for its own reason.
2. Full run three times: `gh workflow run e2e.yml --ref e2e-batches -f repeat=3` for the default set, plus `-f tests="23 24" -f repeat=3`. Fix flakes. Measure how long one full pass takes and correct the "about 20 min" in `ship.sh` and `CLAUDE.md` if it's off.
3. Delete this file, then ship with `scripts/ship.sh --no-check "End-to-end tests"`. (`check.sh` needs an Android SDK, which the laptop lacks: `/opt/android-sdk` has only platform-tools. CI's `unit` job covers the unit tests.) This is also the first real run of the new wait.
4. After the merge, delete the remote branches `e2e-batch-a` to `-f`, `e2e-tests`, `e2e-break` and `e2e-break2`. The PC still has worktrees `../stronger-e2e-a` to `-e`.
5. The app fixes reach the phone only with a new release. CLAUDE.md asks for before/after screenshots of app changes, which needs the Pixel connected.

## Handy
- Real Maestro on the laptop: `~/.cache/maestro-2.14/maestro/bin/maestro check-syntax <file>`. The `maestro` on PATH is a different program.
- A shard's log is readable as soon as that shard ends, before the whole run does: `gh api --allow-escape-sequences repos/hassanaziz0012/stronger/actions/jobs/<job id>/logs`, then look for `e2e: PASS|FAIL`, `[Failed]` and the `failed - screen` dump.
- `adb: device offline` in the logs is emulator shutdown noise. One `unit` failure (run 50992784121) was junit failing to download, not a test.
- Causes behind most reds: a screen that kept its scroll position, a list row hidden by the keyboard, and Maestro's `launchApp` granting every permission.
