# End-to-end tests

The phone tests live in `e2e/flows/`, one Maestro flow per test (`NN-name.yaml`), plus an optional
`NN-name.sh` when a test needs the host (a server, an app kill, an install).

## Run one test

- **On GitHub:** Actions → **E2E** → *Run workflow*, type the test number in `tests` (`05`, or
  `05 13`), set `repeat` to run the whole selection several times. Leave `tests` empty for every
  test except 23 and 24. The workflow also runs on every pull request, on pushes to `master` and
  before a release, unless only documents changed (`scripts/docs-only.sh`). Test 23 runs after a release is published and test 24 every night.
  The tests are spread over up to 15 emulators by the times in `durations.txt`, which boot while the
  APKs are still building. A push to `master`
  with exactly the files its pull request passed with isn't tested again (nor is the release commit on top). The phone tests
  run only when something changed that goes into the app or into them: `app/`, `gradle/` and the root
  Gradle files, `e2e/` (not this file) or `e2e.yml`. A change to the server alone (`cloud/worker/`,
  `cloud/migrations/`) runs tests 09, 20 and 25, which use it. Changes to scripts, documents, other
  workflows or the rest of `cloud/` get just the unit and cloud tests.
  The **e2e** job is the single check to require for merges.
- **Locally:** you can only do this on a machine with an emulator that has KVM (never the Pixel;
  `run.sh` refuses any serial that is not `emulator-*` with `ro.kernel.qemu=1`).

  ```bash
  ./gradlew assembleE2e --no-daemon
  e2e/run.sh 01            # one test
  e2e/run.sh               # everything present, except 23 and 24
  ```

  Needs `adb`, `maestro` (2.14.0 on CI), `java` (17+), `python3` and `curl` on `PATH`. `E2E_APK`, `E2E_SERIAL` and `E2E_OUT` (default `e2e/out`) are overridable.

Each test gets a fresh install of `app.stronger.e2e`, the notification permission granted, its
logcat cleared, then runs. It fails on a Maestro failure **or** a crash/ANR naming the app in
logcat. Nothing is retried. On failure `$E2E_OUT/NN/` holds `run.log`, `junit.xml`, `screen.png`,
`logcat.txt`, `hierarchy.txt` (one line per node with text, description or id, plus bounds and
enabled/checked/selected: that is how to see the screen when reading a failure) and Maestro's
output for each flow in `maestro/` (`commands.json` says how long each step took). Every test also writes `$E2E_OUT/NN/junit.xml`, and the summary table is
printed and appended to the job summary.

## How it stays fast

The whole run is meant to finish in 5 minutes. What that rests on, so a change doesn't undo it:

- The phone jobs don't wait for the build: `ci-phone.sh` boots the emulator, `run.sh` warms Maestro up,
  and only then does `ci-wait-for-apks.sh` wait for the APKs.
- One Maestro stays open for the whole run (`MaestroServer.java`). A new `maestro test` or
  `maestro hierarchy` for every step cost 5 to 15 s each. It runs the same flow files with Maestro's
  own code; its header comment says what differs.
- The APK builds reuse the compile state of the last one (`.github/actions/build-apk`), which
  `warm-caches.yml` keeps up to date on `master`.
- A test starts with its data loaded (`load_seed`), not restored by tapping.
- No flow waits for something that isn't coming. `when: visible:`, `optional: true` and
  `repeat: while: notVisible:` all take 7 s to decide that something isn't there, so use them only
  where it usually is.
- `durations.txt` is up to date. The run is as long as its slowest shard.

## Layout

```
e2e/
  run.sh      the runner (device guard, fresh install, logcat, JUnit, artifacts, summary)
  lib.sh      adb_, fresh_app, put_seed, flow, worker_start/stop, api, wait_until, expect_*
  lib-cloud.sh   helpers for the cloud sync tests (9, 20, 25): connect the app, read the server
  MaestroServer.java, maestro.py   the one Maestro of a run, and how lib.sh talks to it
  ci-phone.sh            gets a GitHub runner's emulator, Maestro and Worker ready
  ci-wait-for-apks.sh    waits for the APKs the other jobs build
  already-tested.sh      which jobs of a run have nothing to do
  proxy.py    stands between the phone and the Worker and fails sync uploads on demand
  shared/     the repeated steps, as sub-flows
  flows/      NN-name.yaml (Maestro) and optionally NN-name.sh
  durations.txt  how long each test takes, to share them out evenly
  seed.py     writes a version 3 backup
  seeds/      the seed scenarios it loads
```

## Adding a test

1. Add `e2e/flows/NN-name.yaml`. If it needs the host, add `e2e/flows/NN-name.sh` instead; it is
   sourced by `run.sh` with `lib.sh` already loaded, and running under `set -e`.
2. If it needs seeded history, put `# seed: <scenario>` in the YAML header (the first lines,
   before `---`): the app then starts with that scenario of `e2e/seed.py` in it. A `.sh` test
   calls `load_seed <scenario>` instead.
3. Prefer the shared flows below. Use `extendedWaitUntil` on specific text instead of sleeps:
   the app has endless clocks, so `waitForAnimationToEnd` never returns.
4. Add its time to `durations.txt` once it has run on GitHub.
5. Check the syntax without a device: `maestro check-syntax e2e/flows/*.yaml e2e/shared/*.yaml`.

### Shared flows and their parameters

| File | Parameters | What it does |
|---|---|---|
| `shared/launch.yaml` | — | `launchApp` and waits for the Workout home screen |
| `shared/start-empty.yaml` | — | taps *Start an empty workout*, waits for the editor |
| `shared/name-workout.yaml` | `WORKOUT_NAME` | replaces the default workout name at the top of the editor |
| `shared/add-exercise.yaml` | `EXERCISE`, `SEARCH` | opens the picker, searches `SEARCH`, picks `EXERCISE`, taps *Add 1 exercise* |
| `shared/log-set.yaml` | `EXERCISE`, `SET`, `WEIGHT`, `REPS` | types the weight and reps of set `SET` and ticks it |
| `shared/finish-workout.yaml` | — | *Finish*, confirms the dialog, waits for *Workout complete* / *New records!* |
| `shared/done.yaml` | — | taps *Done* on the finished screen, waits for the Workout tab |
| `shared/add-set.yaml` | `EXERCISE`, `SET` | adds one more set; an exercise added by hand starts with one |
| `shared/pick-downloads.yaml` | — | opens the Downloads folder in Android's file picker |
| `shared/restore-and-go-home.yaml` | — | launch, `restore-seed.yaml`, back to the Workout tab |
| `shared/tab.yaml` | `TAB` | taps a bottom tab: `Profile`, `History`, `Workout`, `Exercises` |
| `shared/go-to-settings.yaml` | — | Profile → Settings |
| `shared/restore-seed.yaml` | — | Settings → *Restore a backup* → the real file picker → *Downloads* → `stronger-seed.json` → confirm → waits for *Restored* |

`EXERCISE` is a Maestro text selector, which is a **full-match regex** (it matches
`contentDescription` too). Escape regex characters: in single-quoted YAML, so the backslash
survives, write `'Bench Press \(Barbell\)'`; in a `.sh` use `"$(rx 'Bench Press (Barbell)')"`.
`SEARCH` is the plain text typed into the picker's search box to narrow the list. Make it only
part of the name (`Bench Press (Barbel`): if it equals the full name, `tapOn` hits the search box,
not the row.

```yaml
- runFlow:
    file: ../shared/add-exercise.yaml
    env:
      EXERCISE: 'Bench Press \(Barbell\)'
      SEARCH: "Bench Press"
```

## lib.sh

For `.sh` tests (all shell helpers run against `adb -s "$E2E_SERIAL"` only):

- `adb_ ...` — adb with the emulator serial.
- `fresh_app` / `app_clear` — uninstall+install `app.stronger.e2e` (or wipe its data), grant
  `POST_NOTIFICATIONS`.
- `load_seed <scenario>` — generate a seed and put it in the app, through a door only the e2e build
  has (`app/src/e2e`). It ends in the same restore code as Settings → *Restore a backup*, whose
  screens tests 7 and 8 go through.
- `put_seed <scenario>` — only push the seed to `/sdcard/Download/stronger-seed.json`, for
  `shared/restore-seed.yaml` to restore through the screens.
- `flow <file> [-e K=V ...]` — run a Maestro flow (always passes `APP_ID`).
- `worker_start` / `worker_stop` — run the real Worker from `cloud/` locally on port 8787 with
  made-up tokens (`e2e-sync-token`, `e2e-edit-token`, `e2e-read-token`), a fresh `--persist-to`
  temp dir and `wrangler d1 migrations apply stronger --local`. The phone reaches it at
  `$E2E_WORKER_PHONE_URL` (`http://10.0.2.2:8787`), the host at `$E2E_WORKER_LOCAL_URL`. Never
  `--remote`, never `npm run migrate`, never `cloud/.secrets`.
- `api <METHOD> <path> [json]` — call the local Worker with the sync (write) token; set
  `E2E_API_TOKEN=$E2E_READ_TOKEN` (or the edit token) for other scopes.
- `wait_until <seconds> <command...>` — retry a command once a second until it succeeds.
- `screen_has <regex> [seconds]` — wait for text on the phone's screen; false if it never shows.
- `expect_eq`, `fail` — print what was expected and end the test. So does a `flow` that doesn't pass.
- `check_backup <scenario> [workout...]` — checks the backup the app saved in Downloads against the
  seed, set for set, plus the named workouts.
- `download_release latest|previous <dir>`, `resign_apks <dir> <apk...>` — published APKs, for tests
  8 and 23. Those two use the real id `app.stronger`.
- `rx '<text>'` — escape text for a Maestro selector; `hierarchy_text`, `screenshot <file>`,
  `logcat_save <file>`, `logcat_clear`, `logcat_crash <file>`, `app_stop`, `app_start`.

## Gotchas

- Maestro's `launchApp` grants every permission. A test about a permission prompt starts the app
  with `app_start` instead (test 24).
- After a tick, the rest toolbar covers the bottom of the live workout. Fill in lower sets first.
  "Skip" is on it and on the effort row, so detect a rest by `\+15`.
- `restore-seed.yaml` ends on Settings, which has no tab bar: go `back` first.
- Reading a countdown twice on a slow emulator can take 15 s: count the time that passed (test 10).
- The CI runner has no `rg`; use `grep` in scripts that run there.
- Only emulators. `run.sh` aborts unless the serial starts with `emulator-` and
  `ro.kernel.qemu` is 1. Never run any of this against the Pixel.
- Never run `npm run migrate`, `npm run deploy` or anything with `--remote`; `worker_start` uses
  only `--local` and its own `--persist-to` directory. Never read `cloud/.secrets`.
- Never run an emulator on the user's computer, which can't handle one, or work around anything
  there that blocks it: check the phone tests on GitHub. Tests 21 and 22 need no emulator.
- The tick button's description is `Complete <exercise> set <n>` and `Mark <exercise> set <n> not
  done` once ticked; the number cells are `<exercise> set <n> weight` / `... reps`.
- A blank set can't be ticked with no history to fill it from: type the numbers first.
- The workout name field holds a default name (`Morning Workout`, `Afternoon Workout`, ...)
  until typed over; `name-workout.yaml` taps that text. Finishing replaces a default name with
  what was trained, but keeps a name you typed.
- Words repeat: `Finish` is on the toolbar and in the dialog, `History` is a tab and a title.
  Search or filter before tapping something that can appear twice.
- `Add exercises` in the editor has two leading spaces in its text; match it as `.*Add exercises`.
- Restore goes through the real Android file picker: the picker opens on Recent, so the flow
  opens the roots drawer (`Show roots`) and taps `Downloads`.
- The restore result is a dialog titled `Restored` with an `OK` button (not a toast).
- The text of an extended floating button isn't in the accessibility hierarchy. So for the
  exercise picker's *Add 1 exercise*, `add-exercise.yaml` hides the keyboard and taps the
  bottom-right corner (`76%,92%`) by position.
- Default `worker_start` creates `cloud/dist/index.html` if the web app hasn't been built
  (`dist/` is gitignored); tests 21 and 22 need the real `npm run build`.
- Animations are disabled on the emulator by `run.sh`, but clocks tick forever,
  so wait on text, never on idle.
