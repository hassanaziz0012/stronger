# Issues

**Status: all 37 were worked through after 1.0.11.** What was decided or left:

- #2: readings are dropped only when the sync token expired, and only from the last 30 days.
- #3: Connect warns when the cloud has more workouts, and lets you go ahead or cancel. The server itself doesn't refuse.
- #8: undo refuses, with the reason, when something it would delete is in use.
- #9: the preferred app's recording counts, else the longest. Nights older than two weeks change only after a full re-read (Settings → Preferred source).
- #19: weight and reps stay on a replaced exercise; its goals come from its own last time.
- #23: no figure without a weigh-in in the period. #27: still typed as decimal minutes.
- #33: the clock is read only where it's shown. The saving wasn't measured.
- #35: 6 warnings remain in development packages; fixing them needs `--force`.
- #37: `ui-tooling` stays, for the layout inspector.

The findings below are as written at the time.

Full-codebase audit at version 1.0.11 (commit `2a71bb0`). Research only: no code was changed.
Ranked from highest to lowest priority. Kotlin paths are relative to `app/src/main/java/app/stronger/`; everything else is relative to the repo root.

How each finding was checked:

- **Reproduced**: the code was run, in a throwaway test or script that has been deleted.
- **Read**: confirmed by tracing the code and its callers, not run.
- **Partly unconfirmed**: the part that isn't proven is named.

"Business logic: yes" means the fix changes what the user sees or how the app behaves. Ask the user before fixing it.

Baseline: `scripts/check.sh` passes (Kotlin unit tests, debug build, 77 cloud tests), and so does `npm run typecheck`.

| Severity | Issues |
|---|---|
| Critical | none |
| High | #1–#5 |
| Medium | #6–#19 |
| Low | #20–#37 |

---

## High

### #1 Finishing an evenly spread workout crashes the app

- **Location:** `data/SessionOps.kt:679-693` (`trainedName`), called from `finishWorkout` in `data/Repository.kt`
- **Severity:** high
- **Plain English:** If you do an unnamed workout that hits six or more body parts equally, tapping Finish crashes the app every time, so you can't save the workout until you rename it.
- **Details:** Only body parts with at least a fifth of the sets are kept. With six equal parts each has 16.7%, so the list is empty and `main.last()` throws. Reproduced: three sets each of chest, back, shoulders, arms, legs and core gives `NoSuchElementException: List is empty`. It needs an empty workout (no template) that still has its default name. Nothing on the way catches it.
- **Suggested fix:** Return "Full Body" when `main` is empty. Add the six-part case to `AutoDetectTest`.
- **Business logic:** no (the function's own comment already says four or more parts make "Full Body").

### #2 Restoring on a new phone can delete imported body-weight history

- **Location:** `health/HealthSync.kt:290-297` (`importBody`), `data/ImportExport.kt:62-65` (`restore`)
- **Severity:** high
- **Plain English:** After moving to a new phone and restoring a backup, weight and body-fat readings that came from a scale can be deleted from the phone, and then from the cloud copy too.
- **Details:** Read. With no changes token, `importBody` reads all of Health Connect and then deletes every stored measurement whose `hcId` it didn't see: `if (types.size == 2) dao.hcIds().filter { it !in seen }.forEach { dao.deleteByHcId(it) }`. The comment says this is for an expired token, but it also runs on a first read, after `restore` (which clears the token) and when the granted types change. A new phone's Health Connect doesn't have the old record ids. The delete triggers stamp the rows, so the next sync removes them from the cloud. It needs Health Connect on with both weight and body-fat reading allowed.
  Partly unconfirmed: on the same phone, if the history permission isn't granted, Health Connect may return only about 30 days, so an expired token could delete older readings too. That is platform behaviour and wasn't tested.
- **Suggested fix:** Prune only when the token really expired, and only rows inside the period Health Connect can return. Never prune on a first read or after a restore. Add a test around the decision, pulled out as a pure function.
- **Business logic:** yes (old readings are kept, even ones deleted in the other app in the meantime).

### #3 Connecting a new phone to cloud sync wipes the cloud copy without warning

- **Location:** `data/CloudSync.kt:559` (`connect`), `data/CloudSync.kt:760` (`val reset = manifest == null`), `cloud/worker/index.ts` (`if (body.reset)`), `ui/profile/CloudSyncScreen.kt` (`ConnectForm`)
- **Severity:** high
- **Plain English:** If you connect a new or wiped phone to cloud sync before restoring your backup, your whole cloud history is replaced with the nearly empty phone, and nothing warns you.
- **Details:** Read. Connecting deletes the manifest, and a sync with no manifest sends `reset: true`, which empties every table. The pull before it brings back only rows last changed from the cloud, so phone-made workouts aren't restored first, and the server's 409 guard doesn't trigger. "Upload everything again" shows a warning for the same action; Connect doesn't. D1 has its own point-in-time recovery, which may help afterwards (not checked).
- **Suggested fix:** Before connecting, compare the server's row counts with the phone's. If the server holds more workouts, stop and ask. The server could also refuse a reset that would remove most of its rows unless told to go ahead.
- **Business logic:** yes. Decide whether to warn, refuse, or offer to download the cloud copy.

### #4 Templates that Claude adds appear empty on the phone

- **Location:** `data/Model.kt` (`SessionExercise.key`, `SessionSet.key`), `data/Repository.kt:147-150` (`decodeTemplate`), `.claude/skills/stronger-data/SKILL.md` (the Templates bullet), `cloud/worker/edit.ts` (`checkValue`, `json`)
- **Severity:** high
- **Plain English:** If you ask Claude to create or rewrite a workout template, it can arrive on your phone with no exercises in it, and saving it there would erase what Claude wrote.
- **Details:** Reproduced. The skill lists the fields as `exerciseId`, `note`, `restSeconds`, `supersetId` and `sets`, but the app also requires a `key` on every exercise and set. Decoding JSON written as documented throws `MissingFieldException`, which `templateExercises` turns into an empty list. The Worker only checks that the value is an array. Templates copied from an existing one keep their keys and work.
- **Suggested fix:** Give both `key` fields a default of `Keys.next()` and add a decode test. Also validate a template's exercises in the Worker (known exercise id, `sets` is a list).
- **Business logic:** no.

### #5 Workouts and exercises added by Claude can't be opened in the web app

- **Location:** `cloud/web/src/main.tsx:125,127`, `cloud/worker/index.ts:255,277`
- **Severity:** high
- **Plain English:** Any workout or exercise Claude adds shows up in the web app's lists, but clicking it says "Nothing here".
- **Details:** Reproduced. Rows added through `/api/edit` get negative ids, and the phone keeps them. All four routes match `(\d+)`, which rejects a minus sign. In a test, `/api/workouts` listed workout `-1`, while `/api/workouts/-1` and `/api/exercises/-1` both returned 404.
- **Suggested fix:** Use `(-?\d+)` in all four patterns. Add a Worker test, and a step in `cloud/e2e/22-claude-edit.test.mjs` that opens the added workout.
- **Business logic:** no.

---

## Medium

### #6 A release can go out from code that never reached master

- **Location:** `scripts/release.sh:199`
- **Severity:** medium
- **Plain English:** Releasing from an out-of-date copy of the code can publish a new app version that is missing the latest work.
- **Details:** Reproduced in a scratch repo. `git push origin "$branch" "v$new_name"` isn't atomic: the branch was rejected as out of date, but the tag was accepted. The tag alone starts `release.yml`. The script also never checks which branch it's on, or whether it's behind.
- **Suggested fix:** Use `git push --atomic`. Before bumping the version, fetch, then require the default branch to be level with origin.
- **Business logic:** no.

### #7 The database guard misses the mistake it exists to catch

- **Location:** `scripts/schema-guard.sh:6`, `scripts/check.sh:6`, `scripts/release.sh:114`, `.github/workflows/release.yml` ("Test and build"), `.github/workflows/e2e.yml` (unit job)
- **Severity:** medium
- **Plain English:** If someone changes how data is stored and forgets the required version bump, the safety check can pass, and the update could then fail to open your data.
- **Details:** Read. The guard compares the working tree with `HEAD`, but the schema files are rewritten by the build, which runs after it. A clean checkout on CI therefore always passes. Once a rewritten schema file is committed, the guard passes too, and `MigrationTest` validates against the rewritten file. Test 08 (updating over the last release) is the remaining safety net.
- **Suggested fix:** Run the guard again after the build. On CI, also fail if a schema file that exists in the last release tag has changed.
- **Business logic:** no.

### #8 Undoing a cloud edit can leave sets without an exercise

- **Location:** `cloud/worker/edit.ts:385-420` (`undo`)
- **Severity:** medium
- **Plain English:** If Claude adds an exercise, you train with it, and the addition is then undone, your logged sets are left pointing at an exercise that no longer exists.
- **Details:** Reproduced. `undo` only checks whether the edit's own rows changed since. It skips the "still in use" checks that `plan` makes for deletes. After syncing a set that used the added exercise, undo returned 200 and left the set orphaned. The phone applies the same delete, since `sets.exerciseId` has no foreign key. Added machines and progression steps have the same gap. For an added workout, sets logged to it later are orphaned in the cloud.
- **Suggested fix:** Run the same usage checks on the rows an undo would delete, and refuse with a clear message.
- **Business logic:** yes (some undos would be refused).

### #9 Sleep is counted twice when two apps record the same night

- **Location:** `health/HealthSync.kt:536-539` (`preferNights`), `health/HealthSync.kt:637` (`dailySummaries`)
- **Severity:** medium
- **Plain English:** If two apps both record your night, the app can add them together and show about 16 hours of sleep.
- **Details:** Read. Nights are filtered to the preferred apps and then summed per day. By default the preferred list is every known wearable app, including Google Fit and Health Sync, so two of them on one night are both kept. "All sources" does the same. Nothing removes overlapping sessions. Deep, light, REM and awake totals are affected too.
- **Suggested fix:** Among sessions that overlap in time, keep one (the preferred app's, else the longest). Keep adding naps that don't overlap.
- **Business logic:** yes (past sleep figures may change).

### #10 "Sync now" does nothing while a failed sync is waiting to retry

- **Location:** `data/CloudSync.kt:531`, `ui/profile/CloudSyncScreen.kt` ("Sync now")
- **Severity:** medium
- **Plain English:** After a sync fails, tapping "Sync now" can do nothing for many minutes, with no message.
- **Details:** Read. A failed job waits with a growing delay (30 seconds, doubling, up to 8 tries). New requests use `ExistingWorkPolicy.KEEP`, so WorkManager drops them while that job is pending. Connect and "Upload everything again" go through the same call, and the `verify` flag is lost as well.
- **Suggested fix:** For taps by the user, use `REPLACE` when no sync is running.
- **Business logic:** no (the button does what it says).

### #11 The stronger-data skill reports wrong bests

- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:573-576` (`exercise_table`)
- **Severity:** medium
- **Plain English:** When you ask Claude for your best lift, it can quote a warm-up set, and for assisted exercises it quotes your weakest set as your heaviest.
- **Details:** Read. The "Best e1RM" and "heaviest" queries don't exclude warm-ups, although the table below them and `plates_table` do. For `ASSISTED_BODYWEIGHT`, `weight_kg` is the help you got, so the highest number is the worst set.
- **Suggested fix:** Add `type != 'WARMUP'` to both queries. For assisted exercises, skip e1RM and report the least assistance.
- **Business logic:** no.

### #12 The skill can save workout times in the wrong time zone

- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:732-737` (`user_tz`)
- **Severity:** medium
- **Plain English:** If Claude can't download your data just before logging a workout, it can save the workout several hours off.
- **Details:** Read. When there's no local copy and the download fails, `user_tz` catches the exit and falls back to UTC. `cmd_edit` then converts "18:30" as UTC and posts it. The local copy is deleted after every applied edit, so this state is common. The edit only lands if the download fails but the post works.
- **Suggested fix:** Stop with an error when a `*_at` value needs converting and the time zone isn't known.
- **Business logic:** no.

### #13 Rep targets or focus metrics may not be saved

- **Location:** `ui/workout/ExerciseBlock.kt:675-692` (`ExerciseDialogs`)
- **Severity:** medium
- **Plain English:** Changing an exercise's rep targets or focus metrics during a workout can occasionally not be saved, with no error.
- **Details:** Read; how often it happens is unconfirmed. The coroutine scope is created inside the `when` branch that disappears when the sheet closes. Save closes the sheet and launches the write in that scope, so the next recomposition can cancel it. The exercise page uses a scope that outlives the sheet and is safe.
- **Suggested fix:** Create the scope once at the top of `ExerciseDialogs`, outside the `when`.
- **Business logic:** no.

### #14 Edits to a template or past workout are lost if Android closes the app

- **Location:** `ui/workout/SessionEditor.kt:167-205` (`LocalEditor`)
- **Severity:** medium
- **Plain English:** If you switch apps while editing a template and Android closes Stronger in the background, your changes are gone when you come back.
- **Details:** Read. `LocalEditor` holds the session in memory only and reloads it from the database. The name and notes fields use `rememberSaveable`, so they can show the typed text while the session underneath has the old value, and Save then stores the old one. The live workout is safe because it's saved to a file.
- **Suggested fix:** Keep the session and end time in a `SavedStateHandle`.
- **Business logic:** no.

### #15 Changing the preferred health source stops if you leave the screen

- **Location:** `ui/profile/SettingsScreen.kt:400`
- **Severity:** medium
- **Plain English:** After you pick a different health app, leaving Settings too soon means older days keep using the previous one.
- **Details:** Read. The two-year re-read runs in the screen's scope, so pressing Back cancels it. Later runs only re-read the last 14 days. Nothing on screen says it's still working.
- **Suggested fix:** Run it on `HealthSync`'s own background scope.
- **Business logic:** no.

### #16 The release signing check passes when it can't check

- **Location:** `.github/workflows/release.yml` ("Check the signing certificate", the `prev=` line)
- **Severity:** medium
- **Plain English:** If GitHub has a hiccup during a release, the check that your phone can install the update is skipped without a word.
- **Details:** Read. `prev=$(gh release list … || true)` turns a failed call into an empty value, which the script treats as "there is no earlier release". An APK signed with a different key could then be published.
- **Suggested fix:** Run `gh release list` on its own line and fail if it fails. Skip the comparison only when it succeeds with no results.
- **Business logic:** no.

### #17 Cloud releases can get the wrong notes

- **Location:** `scripts/release.sh:91,169-173`
- **Severity:** medium
- **Plain English:** Releasing from a cloud session without writing notes can fill the changelog with every commit message in the copy.
- **Details:** Read. Shallow cloud clones have no tags, so `last_tag` is empty and `git log` has no starting point. The "tag already exists" check also looks only at local tags.
- **Suggested fix:** Run `git fetch --tags` first, and stop if no earlier tag is found and no notes were given.
- **Business logic:** no.

### #18 A finished workout can leave a blank screen behind

- **Location:** `ui/Nav.kt:94,102,127`, `ui/workout/SessionEditor.kt` (`val s = session ?: return`)
- **Severity:** medium
- **Plain English:** If you open an exercise during a workout and then tap the workout notification, going back after you finish can land you on an empty screen.
- **Details:** Read. `launchSingleTop` only avoids a duplicate when the workout is already the top screen. From an exercise page, the notification adds a second copy. Finishing removes only the newer one, and the older one draws nothing once there's no session.
- **Suggested fix:** Return to the existing live-workout screen when there is one, and leave the screen when the session is gone.
- **Business logic:** no.

### #19 Replacing an exercise keeps the old exercise's goals

- **Location:** `data/SessionOps.kt:46-47` (`replaceExercise`), `data/ActiveWorkout.kt` (`refreshHistory`)
- **Severity:** medium
- **Plain English:** If you swap an exercise mid-workout, the "ready to progress" badge can judge the new exercise by the old one's weight.
- **Details:** The kept values are reproduced; the badge effect is read. After a replace, a set still had `goal=10, goalKg=100.0` and also `weightKg=100.0`. `withGoals` skips sets that already have a goal, and replaced exercises aren't in the `regoal` list. The old goal is saved to history. It matters most for exercises with no rep range.
- **Suggested fix:** Clear `goal` and `goalKg` on replace, and capture goals again for the new exercise.
- **Business logic:** yes. Ask whether the old exercise's weight and reps should carry over at all.

---

## Low

### #20 Removing a machine mid-workout can leave sets pointing at nothing

- **Location:** `data/Repository.kt:133-137` (`removeMachine`), `ui/workout/MachineSheet.kt:105-110`
- **Severity:** low
- **Plain English:** If you log sets on a new machine and remove that machine before finishing, those sets lose its name.
- **Details:** Read. A machine is deleted, not archived, when no saved set uses it. Ticked sets in the live workout aren't counted, and neither are templates.
- **Suggested fix:** Archive the machine if the live workout or a template uses it.
- **Business logic:** no.

### #21 The web app shows the worst assisted set as the best

- **Location:** `cloud/web/src/pages/shared.tsx:8-13` (`bestSet`)
- **Severity:** low
- **Plain English:** On workout cards in the web app, assisted exercises show the set where you had the most help as your best.
- **Details:** Reproduced with the scoring formula: of 40 kg and 20 kg of assistance for 8 reps each, it picks 40 kg. The score uses est. 1RM, which goes up with assistance.
- **Suggested fix:** For assisted exercises, prefer the least assistance, then the most reps.
- **Business logic:** no.

### #22 The Exercises tab can crash on unusual names

- **Location:** `ui/exercises/ExercisesScreen.kt:190-199`
- **Severity:** low
- **Plain English:** Naming one custom exercise with a number and another with an emoji can make the Exercises tab crash whenever it's sorted by name.
- **Details:** Read. Both get the header "#", but digits sort before A and emoji after Z, so the key `h#` is used twice, which Compose rejects. Accented first letters can do the same.
- **Suggested fix:** Group exercises by letter before adding headers, so each header appears once.
- **Business logic:** no.

### #23 Weight change shows "+0" when you haven't weighed in

- **Location:** `data/Insights.kt:129-133` (`trendChange`), `cloud/web/src/charts.tsx` (`trendChange`)
- **Severity:** low
- **Plain English:** If you last weighed yourself 10 days ago, the app says your weight changed by 0 this week instead of saying it doesn't know.
- **Details:** Reproduced (result `0.0`). The start and end are the same reading. The comment promises null without data on both ends. The web copy has the same logic (read).
- **Suggested fix:** Return null when the newest reading is older than the period. Change both copies.
- **Business logic:** yes (the figure disappears in that case).

### #24 A double tap can create two templates or close too many screens

- **Location:** `ui/workout/SessionEditor.kt:242-251,365`, `ui/workout/Finished.kt:99,241`, `ui/Nav.kt:93`
- **Severity:** low
- **Plain English:** Tapping Save twice quickly can create the template twice.
- **Details:** Read; whether the second tap lands in time is unconfirmed. Save has no "already saving" state outside the live workout, and `back()` always goes back one more screen. "Save as template" on the Done page only disables itself after the save finishes, and forgets that it did when you rotate the phone.
- **Suggested fix:** Add a saving flag, ignore `back()` unless the current screen is active, and use `rememberSaveable` for `savedTemplate`.
- **Business logic:** no.

### #25 Rotating the phone clears forms, and one filter forgets itself

- **Location:** `ui/exercises/ExercisesScreen.kt:129` (body-part filter), `ui/exercises/ExerciseSheets.kt`, `ui/exercises/ProgressionsCard.kt`, `ui/profile/BodyScreen.kt`, `ui/profile/CloudSyncScreen.kt` (`ConnectForm`)
- **Severity:** low
- **Plain English:** Turning the phone sideways while filling in a form clears it, and the body-part filter resets each time you open an exercise.
- **Details:** Read. These use `remember`, not `rememberSaveable`, and the manifest doesn't lock rotation. The search text and sort order beside the filter are already kept.
- **Suggested fix:** Use `rememberSaveable`. Leave the sync token out, so it isn't written to saved state.
- **Business logic:** no.

### #26 New exercises are sometimes guessed as cardio or timed

- **Location:** `data/ExerciseGuess.kt:39-40`
- **Severity:** low
- **Plain English:** Adding "Walking Lunge" or "Hang Clean" suggests the wrong type of exercise, so you have to correct it.
- **Details:** Reproduced. "Walking Lunge" and "Farmer Walk" give cardio, and "Hang Clean" gives a timed exercise, because "walk", "walking" and "hang" match anywhere in the name.
- **Suggested fix:** Add phrases such as "walking lunge", "farmer walk", "hang clean" and "hang snatch" ahead of the single words, with tests.
- **Business logic:** no.

### #27 Typing cardio minutes can change what you typed

- **Location:** `ui/workout/ExerciseBlock.kt:940-942`
- **Severity:** low
- **Plain English:** Typing 1.01 minutes for a run turns into 1.02 as you type.
- **Details:** Read. Minutes are stored as whole seconds and turned back into rounded minutes: 1.01 → 61 s → 1.02. The cell sees a different number and replaces your text.
- **Suggested fix:** Give the cell a `same` check that compares whole seconds, or use M:SS entry as timed exercises do.
- **Business logic:** only if you switch to M:SS entry.

### #28 One bad measurement can block Health Connect sync

- **Location:** `health/HealthSync.kt:219-224` (`syncAll`), `ui/profile/BodyScreen.kt` (`MeasurementSheet`)
- **Severity:** low
- **Plain English:** Typing body fat as 180 instead of 18.0 may stop health syncing until you fix that entry.
- **Details:** Partly unconfirmed. The app accepts any value above 0 and builds all records without catching errors one by one (read). That Health Connect rejects a percentage above 100 wasn't tested.
- **Suggested fix:** Limit body fat to 100 or less in the form, and skip records that can't be built.
- **Business logic:** no.

### #29 Sets can be mixed up when an exercise appears twice in a workout

- **Location:** `data/Database.kt:472-484` (`observeExerciseSets`, `exerciseSets`)
- **Severity:** low
- **Plain English:** If the same exercise is in a workout twice, its history can list the sets in the wrong order.
- **Details:** Read. Both queries sort by workout start and set number, not by the exercise's position, so the two blocks are interleaved. The Worker's `/api/exercises/:id` does the same.
- **Suggested fix:** Sort by `startedAt DESC, exerciseIndex, setIndex` in all three. Check that record trophies still come out the same.
- **Business logic:** no.

### #30 A backup taken during a sync could be unrestorable

- **Location:** `data/ImportExport.kt:30-44` (`export`)
- **Severity:** low
- **Plain English:** In a rare case, a backup made at the exact moment data changes can't be restored later.
- **Details:** Read. The tables are read one after another without a transaction. If a workout is saved between reading workouts and reading sets, the file has sets with no workout, and `restore` rejects the whole file. The window is very short.
- **Suggested fix:** Wrap the reads in `db.withTransaction`, as `CloudSync.snapshot` does.
- **Business logic:** no.

### #31 The web app's streak and history can be out of date

- **Location:** `cloud/web/src/pages/Overview.tsx:13` (`weekStreak`), `cloud/web/src/pages/History.tsx:12,38`
- **Severity:** low
- **Plain English:** In countries that change their clocks, the web app can show a streak of 0 for a week, and History doesn't show new workouts until you reload the page.
- **Details:** The clock part is reproduced for New York: `week -= WEEK` lands an hour away from the real start of last week, so the lookup misses. It has no effect in a time zone without clock changes. History reuses its saved list and never refreshes it (read).
- **Suggested fix:** Use `startOfWeek(week - WEEK / 2)` for the first step too. Refresh History's first page in the background.
- **Business logic:** no.

### #32 Screen readers miss some information

- **Location:** `ui/components/FocusMetrics.kt:107-113`, `ui/profile/SettingsScreen.kt:397-406`, `ui/history/HistoryScreen.kt:277`, `ui/charts/Charts.kt`
- **Severity:** low
- **Plain English:** Someone using a screen reader can't tell which options are ticked, which days had a workout, or what the charts show.
- **Details:** Read. The checkbox and radio rows use `clickable`, not `toggleable` or `selectable`. Workout days differ only by colour and shape. The charts have no description.
- **Suggested fix:** Use `toggleable` and `selectable`, and add content descriptions to workout days and charts.
- **Business logic:** no.

### #33 The workout screen redraws every second

- **Location:** `ui/workout/SessionEditor.kt:305`
- **Severity:** low
- **Plain English:** The workout screen does more work than it needs to every second, which may use extra battery.
- **Details:** Partly unconfirmed: not profiled. `rememberNow()` is read at the top of the whole editor, including when editing templates and history, where no clock is shown.
- **Suggested fix:** Read the time only in the parts that show it. Measure before and after.
- **Business logic:** no.

### #34 Script and workflow hardening

- **Location and details** (all read):
  - `scripts/release.sh:199-204`: `--draft` is ignored with `--ci`, so a public release is published. Reject the combination.
  - `scripts/ship.sh:34`: `gh pr view "$branch"` also finds merged pull requests, so reusing a branch name doesn't open a new one. Use `gh pr list --head "$branch" --state open`.
  - `scripts/check.sh:12`: cloud tests are skipped silently when `cloud/node_modules` is missing. Print a warning at least.
  - `.github/workflows/release.yml:23-26`: `contents: write` applies to every job. Give it to the `release` job only.
  - `gradle/actions/setup-gradle@v4` (in the job that holds the signing key) and `reactivecircus/android-emulator-runner@v2` are pinned by tag. Pin them to a commit.
  - `.claude/skills/stronger-data/scripts/stronger.py` (`cmd_fetch`): a network failure prints a stack trace, because only `ensure` catches `Unreachable`.
  - `cloud/worker/edit.ts:363`: `undone_by` is written after the main batch, so a failure in between lets the same edit be undone twice. Put it in the batch.
- **Severity:** low
- **Plain English:** Several small gaps in the release and helper scripts could cause confusion or weaken security a little.
- **Suggested fix:** As listed, per item.
- **Business logic:** no.

### #35 Outdated development packages with known security problems

- **Location:** `cloud/package-lock.json`
- **Severity:** low
- **Plain English:** Some tools used to build the web app have known security problems, but they aren't part of what you or your phone use.
- **Details:** `npm audit` reports 9 (4 moderate, 5 high), all in development packages, including `ws` through `wrangler` and `domutils` through `@preact/preset-vite`. `npm audit --omit=dev` reports 0.
- **Suggested fix:** Run `npm audit fix`, then `scripts/check.sh` and `npm run build`. Don't use `--force`, which would downgrade `@preact/preset-vite`.
- **Business logic:** no.

### #36 Agent instructions: wrong, stale or private text

- **Location and details:**
  - `.claude/skills/stronger-data/SKILL.md:9`: contains a home-folder path with the user's account name, twice, in a public repo. It's also wrong in cloud sessions. Say "run it from the repo root" and drop the absolute path. Git history has it too; rewriting history isn't worth it for this.
  - `CLAUDE.md:7`, `.claude/agents/device-tester.md:12`, `E2E_tests.md:178`: say a hook blocks emulators. This repo's `.claude/settings.json` has no such hook. One may exist on the user's own computers, which couldn't be checked. Commit a small `PreToolUse` hook, which would also make the rule deterministic, or reword it.
  - `CLAUDE.md` (Room bullet): says `schema-guard.sh` checks for a version bump. That isn't reliable until #7 is fixed.
  - `E2E_tests.md:3,5`: says there are 24 tests; there are 25.
  - `E2E_tests.md:170-243` ("For the agent building this"): finished build instructions, batches and open questions that are now settled. Cut the section. Move the safety rules into `e2e/README.md` only if they're missing there.
  - `e2e/README.md`, Gotchas: the search-box tip, the "Add 1 exercise" button, and the regex escaping rule each appear twice in the file. The Layout block leaves out `lib-cloud.sh`, `proxy.py` and `seeds/`.
  - `e2e/README.md`, last line: explains that `e2e/out/` isn't ignored by git. Add it to `.gitignore` and delete the line.
  - `.github/workflows/e2e.yml:12,293-294`: handles `cloud/e2e` not existing, but it does.
- **Severity:** low
- **Plain English:** Some notes that guide AI helpers are wrong, out of date or repeated, which wastes their effort and exposes a folder name.
- **Details:** Each claim was compared with the code or settings.
- **Suggested fix:** As listed, per item.
- **Business logic:** no.

### #37 Dead code and duplication

- **Location and details** (references searched across the repo):
  - `data/Database.kt:365` `ProgressionDao.unassign`: nothing calls it.
  - `health/HealthSync.kt:542` `averageSleepMinutes`: only a test uses it. Delete both the function and that test.
  - `cloud/web/src/icons.tsx`: the `sync`, `notes`, `event` and `schedule` icons are never used, but are bundled.
  - `app/build.gradle.kts:100,103`: `ui-tooling` and `ui-tooling-preview` are included, but there's no `@Preview`. Keep `ui-tooling` if you use Android Studio's layout inspector.
  - `SetType.working()` (`data/Progressions.kt:33`) and `SetType.isWorking()` (`data/SessionOps.kt:188`) are the same function.
  - `ui/charts/Charts.kt:84-107`: the same "nearest point" calculation is written three times.
  - `data/ExerciseGuess.kt`: `"arm"` in `BodyWords` may never match, because `StopWords` also lists it (not run).
- **Severity:** low
- **Plain English:** A few leftovers and repeated pieces make the code slightly harder to maintain.
- **Suggested fix:** Delete or merge, per item.
- **Business logic:** no.

---

## Not covered

- **Nothing was tested on a phone or emulator.** Findings marked Read come from tracing the code.
- **Live services:** the deployed Worker, the real D1 database, GitHub Actions runs, repository secrets and branch rules weren't inspected. `cloud/.secrets` was never opened.
- **Health Connect and WorkManager:** their behaviour is taken from the code and general knowledge, not tested.
- **Only skimmed:** `e2e/flows`, `e2e/shared`, `e2e/seeds`, `cloud/e2e`, `cloud/web/src/style.css`, `data/SeedExercises.kt`, the exported Room schemas, and most existing tests.
- **Git history:** this clone is shallow (50 commits). It was searched for keys, tokens, private addresses and device ids, and only the home-folder path in #36 was found. Older history wasn't available.
- **Performance:** nothing was profiled, and large histories weren't measured.
- **Not reviewed:** visual design, wording, fonts, images, and the user's global Claude configuration outside this repo.
