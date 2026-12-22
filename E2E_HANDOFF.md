# E2E handoff (paused 2026-12-22, ~00:30)

All agents stopped. Everything is pushed to the `e2e-batch-{a..e}` branches. No `-break` branches are left. Batch E's last CI run (50877343137) was still finishing at the pause, so read it first.

Plan: [E2E_tests.md](E2E_tests.md). Runner docs: `e2e/README.md` (on `master`).

## Done and on `master`
- Groundwork from PR #10 (squash-merged as `98e1202`): the `e2e` build type, labels, `e2e/seed.py`, shared flows, `run.sh` and `lib.sh`, and `.github/workflows/e2e.yml`.
- **Test 01** (first workout): passed 3 times in a row on GitHub. The fix was in `e2e/shared/name-workout.yaml`: move the cursor to the end before erasing the default name.
- **Tests 21 and 22** (`cloud/e2e/`, run with `cd cloud && npm run test:e2e`): passed 3 times in a row locally and green in CI's `cloud` job. Each was seen going red when the feature was broken.

## In progress: one branch and worktree per batch
Each batch has its own branch `e2e-batch-<x>` and worktree `../stronger-e2e-<x>`, with its notes in `e2e/HANDOFF-<x>.md` on that branch.

| Batch | Tests | Status at pause |
|---|---|---|
| A | 02, 03, 04, 17 | None green yet, no break runs; latest fixes pushed but not run. **02**: seed restore, Previous and tick auto-fill work; failed at set 2 (only one set exists; fix: tap "Add set"). **03**: never got past adding the exercise (emulator offline, then the picker search issue). **04**: everything through superset and note passed; failed because "Skip" also matches the effort picker (fix: detect rest by `\+15`). **17**: only setup tested. |
| B | 05, 13, 14, 15 | No 3x repeats or break runs. **05**: passed once (run 50877381270). **13**: passed once (50876250326). **14**: the agent says it passed, but I checked: 14 never ran in that run, so it's unverified. **15**: fails at the `Workout` tab tap after the Chest filter, probably because the keyboard covers the tab bar (fix: `hideKeyboard`). |
| C | 06, 07, 16, 18, 19 | No 3x repeats or break runs. Passed once each: **19** (50875427436), **18** (50876738351), **06** (50877605069; the 105 kg workout did gain its record, so no bug). 06 and 19 are `.sh` tests, but C used `flow … \|\| exit 1`, so those passes should be real. **07**: "Weight unit" not visible on the way to Back up (Settings scrolled, or wrong tab); the file-picker steps haven't been reached on CI. **16**: the "Log body weight" button text is missing from the accessibility tree; a tap-by-position fix is pushed but not run. C edited `shared/launch.yaml` (taps "Wait" on the launcher ANR pop-up) and added a tour-screenshots upload step to the workflow. |
| D | 10, 11, 12 | None green yet, no break runs. **10**: the shade and buttons work; Skip failed because the 30 s rest ran out (each Maestro call takes ~10 s). Fix pushed but not run: 60 s rest, buttons tapped by coordinates. **11**: passed once; range widened to 0:04–5:00, not re-run. **12**: Pixel Launcher ANR flake; re-run before changing anything. |
| E | 09, 20 (+25) | Unverified. Part 2 of test 20 is split out as **25** (`25-gym-no-signal-cloud-edit.sh`). It is red at the trophy check (a set edited down still shows PRs = 1), which is the known `CloudSync` bug, so that counts as seen to fail. The first greens for 09 and 20 were fake (see the `set -e` note below). Run 50877343137 with the fixes was still in progress at the pause. The agent added setup-node and `npm ci` in `cloud/` to the phone job, only when a shard has 09/20/25. |
| G | 08, 23, 24 | not started; do last |

## How the agents work
- Brief: `/tmp/e2e-brief.md` (copied below in case /tmp is wiped). Sonnet subagents, one per batch.
- Run tests: push the branch, then `gh workflow run e2e.yml --ref e2e-batch-x -f tests="NN NN" -f repeat=1`. A test is done when a `repeat=3` run is green and a deliberate break on a scratch `-break` branch has gone red.
- No single wait longer than about 4 minutes (cache TTL): `timeout 230 gh run watch <id> --exit-status --interval 30`.

## Cross-batch issues found
- **`.sh` tests can pass when they should fail (fix first).** `run.sh` calls each test as `run_one ... ||`, which turns off `set -e`, so a failed step inside a `.sh` test is ignored. Batch E worked around it in its own `e2e/lib-cloud.sh`. Fix it once in `run.sh`/`lib.sh` (make `flow` and `fail` exit, or run each `.sh` in a subshell with `set -e`). Then re-check every `.sh` green, including D's test 11 'pass'.
- **Add `25` to the workflow's default exclusions** (next to 23 and 24) until the `CloudSync` bug is fixed, or every PR run goes red.
- **`rg` isn't installed on the CI runner**, but `expect_screen` and `expect_file_contains` in `e2e/lib.sh` use it. Fix this once on `master` (switch to `grep -E`, or install ripgrep in the workflow) before merging batches. Batch D worked around it with local `grep` helpers.
- **"Pixel Launcher isn't responding" pop-ups** cover the app on CI emulators (hit by A and D). Make `e2e/shared/launch.yaml` (and the wait after a restore) tap "Wait" when the pop-up is showing (`runFlow` with `when: visible`). A also saw an emulator go "device offline" mid-flow.
- **Picker search:** if the typed search text equals the full exercise name, `tapOn` hits the search field instead of the row. Search with a partial name (e.g. `Bench Press (Barbel`), or make `add-exercise.yaml` tap the row below the search box.
- **After `restore-seed.yaml`** you're on Settings with no tab bar, so tap `Back` before `tab.yaml`. Consider making `restore-seed.yaml` end on the home screen.
- **The `maestro` on PATH isn't Maestro.** Maestro 2.14.0 unzipped at `/tmp/maestro-dl/maestro/bin/maestro` runs `check-syntax` locally (may be wiped by a reboot).
- **Shared-file conflicts to resolve when merging:** `e2e/shared/launch.yaml` (C), `.github/workflows/e2e.yml` (C: screenshots step; E: node + `npm ci` in the phone job). Merge C's launch.yaml fix to `master` first: it solves A's and D's ANR flakes.

## Next steps, in order
1. Read each `HANDOFF-<x>.md` and resume each batch: a fresh Sonnet agent with the brief, pointed at its existing branch and worktree and its handoff file.
2. Merge each finished batch into `master`, resolving any shared-file conflicts here.
3. Fix audit problem 1, the trophy recompute bug in `CloudSync.sync()` (~CloudSync.kt:582). Test 20 part two should go from red to green.
4. Batch G (08, 23, 24).
5. Problems 2 and 3: make `ship.sh` wait for the checks, and make releases require a green e2e run.
6. Update the "Status: ideas only" line in `E2E_tests.md`, delete this file and the `HANDOFF-*.md` files, and remove the worktrees.

## Agent brief (copy of /tmp/e2e-brief.md)

````markdown
You are writing phone end-to-end tests for Stronger, an Android workout tracker (Kotlin, Compose). The tests are Maestro flows that run on GitHub Actions Android emulators against the R8-shrunk `e2e` build (`app.stronger.e2e`). The foundation and test 01 are merged on `master` and pass on CI.

## Setup
- Main checkout: /home/hassan/Desktop/programming/stronger. Do NOT touch it, its working tree or its branches.
- Create your own worktree: `cd /home/hassan/Desktop/programming/stronger && git fetch origin master && git worktree add ../stronger-e2e-BATCH -b e2e-batch-BATCH origin/master`, where BATCH is your batch letter in lowercase. Work only there.
- Read first: `E2E_tests.md` (your tests, "For the agent building this", "Things that will trip you up"), `e2e/README.md` (runner, shared flows, lib.sh helpers, gotchas), `e2e/flows/01-first-workout.yaml` (a passing example), `e2e/shared/*.yaml`, `e2e/seed.py` and `e2e/seeds/`, `e2e/run.sh`, `e2e/lib.sh`. Read the app's Compose code under `app/src/main/java/app/stronger/` to learn the exact on-screen text and content descriptions. Don't guess them.

## How to run your tests (on GitHub only)
- Never run an emulator locally (a hook blocks it), never use adb against any real device, and never run Gradle locally (the machine is low on RAM).
- Check syntax locally: `maestro check-syntax e2e/flows/NN-*.yaml e2e/shared/*.yaml`.
- Commit and push your branch, then: `gh workflow run e2e.yml --ref e2e-batch-BATCH -f tests="NN NN" -f repeat=1`. Find the run with `gh run list --workflow e2e.yml --branch e2e-batch-BATCH --event workflow_dispatch --limit 1`, and wait in chunks as described below (a run takes about 5–10 minutes).
- On failure, read `gh run view <id> --log-failed`. It prints each failing test's screen hierarchy (every node's text, description, bounds and state) and the run.log tail. `gh run download <id>` gets screenshots and logcat. Fix, push, and run again.
- Once a test passes, do a final run with `-f repeat=3` for that test: all 3 passes must be green.
- No single tool call may block for more than about 4 minutes (prompt cache). Wait for CI in chunks: `timeout 230 gh run watch <id> --exit-status --interval 30; echo exit=$?` (124 = still running, call again). Same 230 s cap for any sleep.

## Rules (from the plan)
- One flow file per test: `e2e/flows/NN-name.yaml`, plus `NN-name.sh` only if the test needs the host (`run.sh` sources it with `lib.sh` loaded).
- No fixed sleeps. Wait for specific text with a timeout (`extendedWaitUntil`). Clocks tick forever, so never wait for idle.
- Each test sets up its own data and doesn't depend on another test running first.
- Check results a user would notice (saved workout, trophy, number), not layout, colours or help-text wording.
- **Seen to fail:** after it passes, break the feature it tests on a throwaway local commit (a small app change, for example making the save skip a set or showing a wrong number), push that to a scratch branch `e2e-batch-BATCH-break`, dispatch it there, confirm it goes red for the right reason, then delete that remote branch (`git push origin --delete e2e-batch-BATCH-break`). Never leave the break on your real branch.
- If a test finds a real app bug, do NOT weaken the check or fix the app yourself. Report the bug with evidence, and leave the test asserting the correct behaviour.
- Shared files: prefer NEW files, such as a new seed scenario `e2e/seeds/<name>.py` (the `# seed: <scenario>` header) or a new shared flow `e2e/shared/<name>.yaml`. Other batches are working in parallel, so any edit to an EXISTING shared file (shared flows, `seed.py`, `run.sh`, `lib.sh`, the workflow) or to app code must be minimal and backward compatible, and listed in your report. App changes are allowed only for test hooks a user wouldn't notice, such as accessibility labels or content descriptions, never behaviour.
- Never read `cloud/.secrets`. Never run `npm run migrate`, `npm run deploy`, or anything with `--remote`.
- Commit with plain messages (no Claude attribution or links), and push only to your own `e2e-batch-BATCH` branch. Don't open PRs and don't merge.

## Report back
Per test: status (3/3 green, or not, and why), the run IDs, the break you used and the red run that proved it. Then: files added, any edits to existing shared files or app code (with why), any app bugs found (with evidence), and anything flaky you noticed.
````
