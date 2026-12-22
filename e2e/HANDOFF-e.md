# Batch E handoff (tests 09, 20, 25)

Branch `e2e-batch-e`. No `-break` branch was created (check: `git ls-remote origin 'e2e-batch-e*'`).

## Status
| Test | Status |
|---|---|
| 09 phone-to-cloud (`flows/09-phone-to-cloud.sh`) | Run 50874641564: green once, but see "set -e" below: that run could not fail on a failed Maestro step, so it is NOT yet trustworthy. Needs a re-run. |
| 20 gym-no-signal, part 1 (`flows/20-gym-no-signal.sh`) | Same: green once in 50874641564, untrustworthy. Its 503 check used a regex that the app's real text ("Server error (503): e2e proxy: no signal") does not fully match, and the failure was ignored. |
| 25 gym-no-signal-cloud-edit, part 2 (`flows/25-gym-no-signal-cloud-edit.sh`) | Expected red today. Run 50874641564 ended red with "the set still shows a trophy it no longer earns": the detail screen showed PRs = 1 after the edit to 50 x 5 and a recovered sync. That is the known CloudSync.sync() bug. (The same run also had a skipped-over earlier failure of the 503 status regex.) |

Latest run: **50877343137** (09 20 25, after the fixes below), still in progress when I stopped. Check it first:
`gh run view 50877343137 --json status,jobs`, `--log-failed` for details.

## Why part 2 is test id 25
run.sh handles one .sh per id, so splitting needed a second id. 25 is red until the app bug is fixed, so the default "all tests" run and PRs will be red because of it. The workflow's exclusion list (`23`, `24`) needs `25` added, or fix the app. I did not edit that.

## Fixed after the first run (in 50877343137)
- run.sh runs tests inside `run_one ... ||`, so `set -e` is off and a failed `flow` did not stop the script. `e2e/lib-cloud.sh` now overrides `fail` and `flow` to exit on failure.
- The status regex now is `Server error \(503\).*`.

## Next steps
1. Read run 50877343137. If 09 and 20 are green, run `-f tests="09 20" -f repeat=3` (all 3 passes green). Fix whatever the now-strict flows reveal.
2. Run 25 once more and confirm it is red only at the final "still shows a trophy" check (that is its "seen to fail" proof; it fails for the right reason, no break branch needed).
3. "Seen to fail" for 09 and 20: break on a scratch branch `e2e-batch-e-break` (e.g. make the app's sync skip uploading sets, or make delete not sync), confirm red, delete the remote branch.
4. Unverified guesses: `Cloud sync` row is reachable by `scrollUntilVisible` on Settings; `More` -> `Delete` on workout detail; typing the URL with `inputText`.

## Files added
`e2e/flows/09-phone-to-cloud.sh`, `20-gym-no-signal.sh`, `25-gym-no-signal-cloud-edit.sh`; `e2e/lib-cloud.sh`; `e2e/proxy.py` (failure-injecting proxy, modes pass/before/after, control at `/__proxy/*`); `e2e/seeds/cloud_small.py`; shared flows `e2e/shared/cloud-*.yaml` (connect, open-screen, leave-screen, leave-detail, log-bench, open-workout, sync-now, delete-open-workout, assert-status).

## Edits to existing shared files
- `.github/workflows/e2e.yml`: two steps in the phone job (setup-node 22, `npm ci` in `cloud/`), only when the shard's tests include 09, 20 or 25. The runner had Node but no `cloud/node_modules`, which `wrangler` needs.
- No app code changed.

## App bug (evidence)
Test 25: after a cloud edit is pulled and the upload then fails (503), the next successful sync does not recompute trophies. Run 50874641564, workout detail still shows PRs 1 and the trophy for a set edited to 50 x 5 that doesn't beat the earlier 60 x 5. Cause as in the plan: `CloudSync.sync()` runs `onPulled` only if the whole sync succeeds, and the pulled marker already moved on. Not fixed, per the brief.

## Flaky/notes
After a failed sync WorkManager backs off (30 s, 60 s, ...), so recovery takes 1-2 minutes; waits are up to 3 minutes. "Sync now" does nothing while a retry is queued (unique work KEEP).
