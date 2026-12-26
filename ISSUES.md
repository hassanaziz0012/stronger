# Issues

A full audit of the repo at `69da11b` (2026-12-26), highest priority first. Nothing has been fixed yet.

Paths starting `ui/`, `data/`, `health/`, `service/` or `update/` are under `app/src/main/java/app/stronger/`. Line numbers are from that commit.

"Verified" says how each one was checked:
- **reproduced**: run in a scratch copy with made-up data, and it went wrong as described
- **read**: the code path was followed from trigger to result, but not run
- **unconfirmed**: likely, but depends on something that couldn't be checked here

"Business logic: yes" means the fix changes what the user sees or how the app decides something. **Ask the user before fixing those.**

---

## #1 Totals and weights shown with their zeros cut off
- **Location:** `ui/Format.kt:17-20` (`clean`), through `formatCompact` at `:62-66`
- **Severity:** high
- **Plain English:** Some numbers are shown wildly wrong, such as 1,199.6 kg lifted appearing as "12", on the workout summary, history, profile and charts.
- **Details:** `"%.0f".format(v).trimEnd('0').trimEnd('.')` has no decimal point when `maxDecimals` is 0, so it strips real zeros. Happens to any non-whole number under 10,000 that rounds to a multiple of 10; common in lbs and for est. 1RM. **Reproduced:** 100.4 → "1", 1199.6 → "12", 99.6 → "1", 0.4 → "" (empty). Also hits `ui/profile/HealthScreen.kt:121` (SpO₂ 99.6 → "1%"), focus chips (`ui/components/FocusMetrics.kt:49`) and chart labels (`ui/exercises/ExercisesScreen.kt:317, 537`).
- **Suggested fix:** Trim only when the text contains a `.`. Add a unit test with the values above.
- **Business logic:** no

## #2 A new phone wipes the stored health history
- **Location:** `health/HealthSync.kt:324, 377-383`; `data/Database.kt:293-315` (`replaceFrom`); `app/src/main/res/xml/data_extraction_rules.xml`
- **Severity:** high
- **Plain English:** After moving to a new phone, up to two years of steps, sleep and heart-rate history can be deleted, from the app and then from the cloud copy too.
- **Details:** Google's backup restores the database, `health_days` included, but `health_daily.xml` (which holds `K_BACKFILLED`) is excluded from it. So the first `collectDaily` on the new phone is a full 730-day one, and `replaceFrom` deletes every stored day and session that Health Connect doesn't return. The new phone's Health Connect usually has little history. The next cloud sync sends the deletions. `importBody` guards against exactly this for body weight ("a new phone's Health Connect never had the readings a backup brought back"); days and sessions have no such guard. The same can happen on "Sync now" or a preferred-source change if Health Connect has less history than the app (history permission refused, or old data auto-deleted). **Reproduced** for `replaceFrom` (10 stored days, 1 returned → 1 left); the rest **read**.
- **Suggested fix:** In a full collection, never delete stored days or sessions older than the earliest one Health Connect returned. Keep the present clean-up for the recent 14-day window. Add a test.
- **Business logic:** no

## #3 Re-uploading everything can leave rows missing from the cloud
- **Location:** `cloud/worker/index.ts:97-98, 117-127, 161-169`; `data/CloudSync.kt:775, 786-812`
- **Severity:** high
- **Plain English:** After restoring an older phone backup, or if the phone's clock was once wrong, some workouts can vanish from the cloud copy and never come back, while the app says it synced.
- **Details:** A reset empties every table but keeps `row_versions`. Re-sent rows older than the stored version are then skipped, although the table is now empty. Triggers: a database restored by Google backup (its `sync_stamps` are older than what the old phone last pushed), or a phone clock that ran ahead and was corrected. The phone marks the rows as sent. Each 6-hourly check then sees the counts differ and re-uploads everything again, in vain. **Reproduced** against the Worker: a reset with older `_t` returns `skipped: 2`, and `workouts` and `sets` end up empty.
  The same clock case also loses ordinary edits: a row sent with an older `_t` is skipped, `/api/changes` doesn't offer it back (its origin is `phone`), and the manifest says it was sent (**reproduced**: the cloud kept the old name).
- **Suggested fix:** On reset, also `DELETE FROM row_versions WHERE origin = 'phone'`; the 409 check already protects cloud changes that weren't pulled. For ordinary pushes, have the server list the skipped ids so the phone doesn't record them as sent. Add Worker tests for both.
- **Business logic:** no

## #4 Editing a past workout can duplicate its sets
- **Location:** `data/Database.kt:519-524` (`WorkoutDao.replace`); `data/CloudSync.kt:316-331`
- **Severity:** high
- **Plain English:** If you edit an old workout on the phone and Claude edits the same workout before the phone syncs, a set can appear twice.
- **Details:** `replace` deletes all the workout's sets and inserts them with new ids, even when only the name changed. A cloud edit to an old set id, made after the phone's edit, is newer than the deletion, so the pull brings the old set back beside its replacement. **Reproduced:** rename a workout (sets 1, 2 become 3, 4), apply a later cloud edit of set 1 → sets 1, 3 and 4, two of them in position 0. In the other order (cloud edit first), the cloud edit is silently lost. It also re-sends every set after any small edit.
- **Suggested fix:** Keep set ids: carry the saved id in the edited session (or match by exercise and set position), update changed rows, insert new ones and delete only removed ones.
- **Business logic:** no

## #5 Two cloud edits at the same moment overwrite each other
- **Location:** `cloud/worker/edit.ts:217-261` (`plan`), `:369-416` (`store`)
- **Severity:** medium
- **Plain English:** If Claude adds two things at once, one can silently disappear even though both are reported as saved.
- **Details:** `plan` reads the lowest id, then `store` writes in a separate batch. Two requests in between pick the same negative id, and the upsert's `ON CONFLICT DO UPDATE` replaces the first row. **Reproduced** with slowed database calls: two parallel adds both returned id -1, one row was left. Changes to one row can also clash, since the whole row is written back.
- **Suggested fix:** Read meta.rev in `plan` and make `store`'s batch fail if it has moved (the log insert already uses a NULL to fail a batch), then retry. Or at least use a plain `INSERT` for new rows.
- **Business logic:** no

## #6 Unpinning a sticky note, then discarding, deletes the note
- **Location:** `ui/workout/ExerciseBlock.kt:452-456, 471-475`; `ui/workout/SessionEditor.kt:510-515`
- **Severity:** medium
- **Plain English:** If you unpin an exercise's permanent note while editing an old workout and then discard the edit, the note is gone for good.
- **Details:** Unpinning moves the text into the draft and clears the exercise's own note in the database at once. Discard drops the draft, so both copies are gone. Pinning then discarding leaves the note in both places. **Read.**
- **Suggested fix:** While editing history, hold sticky-note changes until Save, or hide the pin there.
- **Business logic:** yes, if the pin is hidden

## #7 Dragging within a superset breaks it up
- **Location:** `data/Sections.kt:92-107` (`moveExerciseTo`); test at `app/src/test/java/app/stronger/data/SectionsTest.kt:56-69`
- **Severity:** medium
- **Plain English:** Swapping the order of two exercises done back to back undoes their pairing, in workouts that have sections.
- **Details:** Dropping at the end of a section adds the exercise at the end of the whole list. The "still next to each other" check runs before `withSectionOrder()` puts it back, so it sees a gap and clears the superset. **Reproduced:** A+B in section 1, C in section 2, drag A below B → both lose their superset. The existing test compares the two ids with each other, and null equals null, so it passes.
- **Suggested fix:** Apply `withSectionOrder()` first, then check. Add `assertNotNull` to the test.
- **Business logic:** no

## #8 Cleaning up sync records gets very slow as history grows
- **Location:** `data/Database.kt:627-634` (`pruneStamps`), called from `data/CloudSync.kt:708`
- **Severity:** medium
- **Plain English:** After many workouts, every full sync makes the phone work hard for many seconds and blocks saving meanwhile.
- **Details:** The `NOT IN (… UNION ALL …)` subquery depends on the outer row, so SQLite rebuilds it for each stamp. **Reproduced** with the same SQL on a desktop: 2,000 sets 0.4 s, 5,000 sets 3 s, 10,000 sets 13 s. A phone is slower. It is one write statement and runs on every 6-hourly check and manual sync.
- **Suggested fix:** One delete per table: `DELETE FROM sync_stamps WHERE tableName = 'sets' AND changedAt < :before AND rowId NOT IN (SELECT id FROM sets)`.
- **Business logic:** no

## #9 "Still training?" can come very late
- **Location:** `service/WorkoutService.kt:99, 186-192`
- **Severity:** medium
- **Plain English:** The reminder that you forgot to finish a workout may not arrive while the phone is locked in a pocket, which is when it's needed.
- **Details:** It waits with a coroutine `delay` after releasing the wake lock. The comment at `:100` in the same function says delays don't advance while the CPU sleeps. **Read**; how late it is on a real phone is **unconfirmed**.
- **Suggested fix:** Schedule it with `AlarmManager.setAndAllowWhileIdle`, and cancel it when a set is ticked or the workout ends.
- **Business logic:** no

## #10 Failed writes to Health Connect are never tried again
- **Location:** `health/HealthSync.kt:125-140, 164-176, 206-211`; `data/CloudSync.kt:738-756`
- **Severity:** medium
- **Plain English:** If saving a workout to Health Connect fails once, it never shows up there, and nobody is told.
- **Details:** `background { runCatching { … } }` drops the error. Opening the app only imports; `syncAll` runs only on connect, "Sync now" and restore. The follow-up after cloud changes has the same gap: `K_PULLED` is saved before `onPulled` runs, so if the app is killed or `onPulled` fails, trophies and Health Connect aren't updated for those rows. **Read.**
- **Suggested fix:** Save a "needs sync" flag before writing, clear it on success, and run `syncAll` on the next open if it's still set.
- **Business logic:** no

## #11 "Do it again" measures you against old goals
- **Location:** `data/SessionOps.kt:93-95` (`freshCopy`), `:253`; `ui/history/HistoryScreen.kt:401`
- **Severity:** medium
- **Plain English:** Repeating an old workout can say you're ready to move up when you only met last month's target.
- **Details:** `freshCopy` keeps `goal`, `goalKg` and `goalPlates` from the saved sets, and `withGoals` skips sets that already have a goal. **Reproduced:** a set done for 12 with goal 10 comes back as 12 reps, goal 10. Templates do clear them (`asTemplateExercises`). The old workout's one-time exercise note is copied too.
- **Suggested fix:** Set the three goal fields to null in `freshCopy`. Ask whether one-time notes should be copied.
- **Business logic:** yes, for the notes

## #12 Exercises added mid-workout start with one set
- **Location:** `ui/workout/SessionEditor.kt:640`; `data/ActiveWorkout.kt:154-168`
- **Severity:** medium
- **Plain English:** Adding an exercise during a workout is meant to give you as many sets as last time, but always gives one.
- **Details:** `previous` only holds exercises already in the workout, and loads history for a new one only after it's added. So the lookup is null and falls back to 1. **Read.**
- **Suggested fix:** Load `repo.previousSets(ids)` for the chosen exercises before adding them.
- **Business logic:** yes: people will see more sets than today

## #13 The website disagrees with the app
- **Location:** `cloud/web/src/pages/Overview.tsx:10-18`, `cloud/web/src/format.ts:160-166`, `cloud/web/src/pages/Exercise.tsx:23, 34, 44-46, 51-95, 106-129`, `cloud/web/src/charts.tsx:135`, `cloud/web/src/pages/Health.tsx:97-101`
- **Severity:** medium
- **Plain English:** The website shows different streaks, records and trends from the phone for the same data.
- **Details:** All **read** on both sides:
  1. *Streak:* the web counts weeks that met the goal; the app counts weeks with any workout (`data/Weeks.kt:15-24`).
  2. *Week start:* the web always uses Monday; the app uses the phone's region.
  3. *Progression steps:* the web mixes all steps in charts and records; the app shows one step at a time.
  4. *Rest-pause:* "Most reps", "Best set" and rep records use total reps on the web, reps before the first pause in the app.
  5. *Rep records:* the web needs exactly N reps; the app takes N or more.
  6. *Cardio charts:* the web includes warm-ups.
  7. *Weight trend:* the web caps `keep` at 0.9; `smoothedTrend` (`data/Insights.kt:114`) has no cap.
  8. *Health averages:* the web includes today's unfinished day; the app leaves it out for running totals (`data/HealthHistory.kt:52`).
  9. *Assisted lifts:* no "Least assistance" record on the web, and a session with 0 kg of help is dropped from the chart (`y > 0`).
- **Suggested fix:** Match the app. Send `first_day_of_week` in the sync's meta and add progressions to `/api/exercises/:id`. Put shared cases (input, expected) in a JSON file that both the Kotlin and web tests read, so they can't drift again.
- **Business logic:** yes: ask which streak rule is right (1); the rest follow the app

## #14 The website accepts the token that can change data
- **Location:** `cloud/web/src/main.tsx:40`
- **Severity:** medium
- **Plain English:** If you paste the wrong key into the website, it keeps one that can edit and delete your workouts in the browser.
- **Details:** Sign-in refuses only `scope === 'write'`. `/api/ping` returns `'edit'` for `EDIT_TOKEN`, which is then stored in localStorage. **Read.**
- **Suggested fix:** Accept only `ping.scope === 'read'`.
- **Business logic:** no

## #15 The data skill can't open workouts Claude added
- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:455`
- **Severity:** medium
- **Plain English:** Claude can add a workout but then can't look it up by its number.
- **Details:** Rows added in the cloud have negative ids, and `"-1".isdigit()` is false, so the id is taken for a date and the lookup fails. **Reproduced.**
- **Suggested fix:** `re.fullmatch(r"-?\d+", key)`, and check that argparse lets a negative number through.
- **Business logic:** no

## #16 The data skill can print the wrong column
- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:268-283` (`table`)
- **Severity:** medium
- **Plain English:** When Claude looks up your data, two columns with the same name show the same value, so its answer can be wrong without any warning.
- **Details:** `dict(row)` merges duplicate names. `SELECT w.name, e.name …` shows one of the names in both columns, in table, csv and json output. **Reproduced.**
- **Suggested fix:** Print by position using `cursor.description`, or stop with an error on duplicate names.
- **Business logic:** no

## #17 The data skill slows to a crawl with more history
- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:55-63` (`v_workouts`)
- **Severity:** medium
- **Plain English:** Listing workouts gets slower with every workout and will eventually time out.
- **Details:** Four subqueries per workout scan all sets, and the local copy has no indexes. **Reproduced:** 300 workouts 0.3 s, 800 3.6 s, 1,500 14.4 s, against a 20 s limit.
- **Suggested fix:** After loading, create indexes on `sets(workout_id)` and `sets(exercise_id)`.
- **Business logic:** no

## #18 Overwriting a backup file may corrupt it
- **Location:** `ui/profile/SettingsScreen.kt:140`
- **Severity:** medium
- **Plain English:** Saving a backup over an older, bigger one could leave a file that can't be restored.
- **Details:** `openOutputStream(uri)` uses mode `"w"`, which since Android 10 doesn't promise to empty the file first, so old text can stay at the end. **Unconfirmed**: it depends on the app that stores the file.
- **Suggested fix:** `openOutputStream(uri, "wt")`.
- **Business logic:** no

## #19 Turning the phone can interrupt a restore or delete
- **Location:** `ui/profile/SettingsScreen.kt:123-145, 184`; `ui/history/HistoryScreen.kt:364`; `data/ImportExport.kt:52-68`
- **Severity:** medium
- **Plain English:** Rotating the phone or leaving the screen at the wrong moment during a restore can bring back your workouts but not your settings.
- **Details:** These run in `rememberCoroutineScope()`, which is cancelled when the screen goes away. After the database step but before the settings step, the old settings stay. Leaving during a delete can skip `refreshRecords`, so trophies go stale. The window is short. **Read.**
- **Suggested fix:** Run them in `container.scope` and keep the progress state outside the screen.
- **Business logic:** no

## #20 Long lists in pop-ups can't be scrolled
- **Location:** `ui/workout/ExerciseBlock.kt:722-735`, `ui/workout/SectionUi.kt:189-203`, `ui/workout/SessionEditor.kt:745-765`, `ui/exercises/ProgressionsCard.kt:231-275`
- **Severity:** medium
- **Plain English:** In a long workout you may not be able to reach the last exercises when pairing them, and on a small screen the Save button for a progression step can be out of reach.
- **Details:** Each is a plain `Column` with no `verticalScroll`. **Read**; the number of items that overflows is **unconfirmed**.
- **Suggested fix:** Add `Modifier.verticalScroll(rememberScrollState())`.
- **Business logic:** no

## #21 A local release can be one the phone can't install
- **Location:** `scripts/release.sh` (Phone and GitHub sections); signing in `app/build.gradle.kts`
- **Severity:** medium
- **Plain English:** Releasing from a computer without the signing key publishes an update that every phone refuses.
- **Details:** Without `keystore.properties` the build is signed with the debug key. With no phone connected, the script skips the install and publishes anyway. Only `release.yml` compares certificates, and it skips that when the release already exists. Unlikely, as CLAUDE.md says to use `--ci`. **Read.**
- **Suggested fix:** Before committing the version, compare the APK's certificate with the last release's and stop if they differ.
- **Business logic:** no

## #22 Some risky changes skip the phone tests
- **Location:** `e2e/already-tested.sh` (the last `grep -qE`)
- **Severity:** medium
- **Plain English:** A change to the server can break syncing with the phone and still pass every check.
- **Details:** The pattern leaves out `cloud/`, though phone tests 09, 20 and 25 run the real Worker with the real app. It also leaves out `.github/workflows/e2e.yml`, so a new Maestro or emulator version merges untested, although `e2e/MaestroServer.java` says to run the phone tests for that. The `cloud/` part is a documented choice, for speed. **Read.**
- **Suggested fix:** Add `\.github/workflows/e2e\.yml`. For `cloud/worker/` and `cloud/migrations/`, run only 09, 20 and 25.
- **Business logic:** no, but it makes server pull requests slower

## #23 Backups leave out health history
- **Location:** `data/ImportExport.kt:12-27`; `health/HealthPrivacyActivity.kt:43`; "Back up everything" in `README.md`
- **Severity:** medium
- **Plain English:** The backup file has no steps, sleep or heart-rate history, though the app suggests it does.
- **Details:** `health_days` and `health_sessions` aren't in `Backup`. Health Connect often keeps less than the app does. **Read.**
- **Suggested fix:** Add both tables (format 5), or correct the text.
- **Business logic:** yes

## #24 One flaky build fails all the phone tests
- **Location:** `e2e/ci-wait-for-apks.sh:46-47`; `.github/workflows/e2e.yml:147-171`
- **Severity:** low
- **Plain English:** The tests build the app twice so one failure doesn't matter, but one failure still stops everything.
- **Details:** Both copies upload `failed-e2e-<attempt>-<copy>`, and the waiter gives up on any name starting `failed-e2e-<attempt>`. **Read.**
- **Suggested fix:** For `e2e`, give up only when both copies' markers exist.
- **Business logic:** no

## #25 Undo and delete in cloud edits miss some checks
- **Location:** `cloud/worker/edit.ts:104-134, 253, 438-454`
- **Severity:** low
- **Plain English:** Claude can leave behind broken links, such as a template pointing at a machine that no longer exists.
- **Details:**
  1. Deleting a machine doesn't check templates; the phone does (`Repository.removeMachine`). **Reproduced.**
  2. Undoing a set's deletion after its workout was deleted leaves a set with no workout. **Reproduced.**
  3. Deleting an exercise together with all its sets is refused, as only deleted progressions are ignored. **Reproduced.**
  4. Negative weights and reps are accepted. **Reproduced.**
  5. Rows and the log are each one JSON string, so an edit of thousands of sets would pass D1's 2 MB limit. **Unconfirmed.**
- **Suggested fix:** Check `machineId` in templates; check that restored rows' parents exist; pass every delete list as `ignore`; refuse negative numbers; cap the rows per edit with a clear message.
- **Business logic:** no

## #26 A timed-out cloud edit can be saved twice
- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:705-732` (`api`)
- **Severity:** low
- **Plain English:** If the connection drops while Claude logs a workout, trying again may log it twice.
- **Details:** A lost reply prints "could not reach the cloud" though the edit may be stored. A dropped connection while reading the reply isn't caught at all. **Read.**
- **Suggested fix:** Say "it may have been saved: check `edits` first", drop the cached copy, and catch `OSError` and `http.client.HTTPException`. Better: send a random edit key that the server refuses to store twice.
- **Business logic:** no

## #27 Smaller mistakes in the data skill's numbers
- **Location:** `.claude/skills/stronger-data/scripts/stronger.py:196-203, 287, 425-440, 581-582, 645-659`
- **Severity:** low
- **Plain English:** A few figures Claude reads are misleading, such as a best lift worked out from the machine's help.
- **Details:**
  1. Est. 1RM is computed from the assistance on assisted lifts. **Reproduced.**
  2. Volume is 0, not empty, when a plate's weight isn't known, against what SKILL.md says. **Reproduced.**
  3. `detail` is cut at 40 characters (about 6 sets) and drops the distance of cardio sets with a time.
  4. `vs_30d` compares with the last reading at least 30 days old, however old it is.
  5. Health averages include today's unfinished day.
  6. `--format json` and `csv` are mixed with plain text in `exercise`, and ignored in `health`.
- **Suggested fix:** Fix each as described: null for 1 and 2, no cut for `detail`, show the compared date, end at yesterday, pass the format through.
- **Business logic:** no

## #28 Moving with the menu can split a superset
- **Location:** `data/SessionOps.kt:32-44`; `ui/workout/ExerciseBlock.kt:606-613`
- **Severity:** low
- **Plain English:** "Move down" can leave two paired exercises with another one between them.
- **Details:** `moveExercise` keeps `supersetId` within a section. **Reproduced:** A+B, C; move A down twice → B, C, A with A and B still linked. Dragging lets go in this case.
- **Suggested fix:** Use the check from `moveExerciseTo` (after #7) in both.
- **Business logic:** no

## #29 Exercises swapped or drawn from a pool get no goals
- **Location:** `data/ActiveWorkout.kt:80-98, 171-184`; `data/Pool.kt:106-119`
- **Severity:** low
- **Plain English:** Exercises you swap in from a pool can't earn "Ready to progress" that day.
- **Details:** They get new keys, so they count as fresh, not swapped, and neither `withGoalsFor` nor `withGoalsFromLastTime` covers them. `clearForTargets` doesn't run either, so old template numbers hide the targets. **Read.**
- **Suggested fix:** For fresh exercises that arrive with sets, run `clearForTargets` and `withGoals` as at the start.
- **Business logic:** no

## #30 Removing a step you're using loses its name
- **Location:** `data/Repository.kt:98-107` (`removeProgression`)
- **Severity:** low
- **Plain English:** If you delete a progression step during a workout that uses it, those sets are saved without its name.
- **Details:** It only counts saved sets, so the step is deleted. The workout then saves a `progressionId` that doesn't exist. **Reproduced.** `removeMachine` handles this with its `live` argument.
- **Suggested fix:** Pass the live session in the same way and archive the step.
- **Business logic:** no

## #31 History can load in the wrong order
- **Location:** `data/ActiveWorkout.kt:154-186` (`refreshHistory`)
- **Severity:** low
- **Plain English:** Adding two exercises very quickly could leave the second without its "Previous" numbers.
- **Details:** Each change starts its own load. If an older one finishes last, it overwrites `_previous` and `_bests` with maps that lack the newest exercise. **Unconfirmed**: possible from the code, not seen.
- **Suggested fix:** Cancel the running load when a new one starts, carrying over its `regoal`, `fresh` and `swapped` keys.
- **Business logic:** no

## #32 Cardio can be counted twice
- **Location:** `health/HealthSync.kt:486-491, 649-650`
- **Severity:** low
- **Plain English:** If a watch app and Google Fit both record one run, it counts twice towards your weekly 150 minutes.
- **Details:** Sessions from all apps are added up, with no check for overlap or the preferred source. Sleep has one (`preferNights`). **Read.**
- **Suggested fix:** Where sessions overlap, keep the preferred app's.
- **Business logic:** yes

## #33 Mixed cardio is sent as strength training
- **Location:** `health/HealthSync.kt:697-717` (`exerciseType`)
- **Severity:** low
- **Plain English:** A workout of running and cycling appears as strength training in Health Connect.
- **Details:** Only a single cardio exercise is recognised; two or more fall through to `STRENGTH_TRAINING`. **Read.**
- **Suggested fix:** Use `OTHER_WORKOUT` when every exercise is cardio.
- **Business logic:** yes

## #34 Pausing a set timer keeps the phone awake
- **Location:** `service/WorkoutService.kt:121-125`
- **Severity:** low
- **Plain English:** A paused timer can keep using battery until its goal time would have passed.
- **Details:** `if (timer.paused) return` leaves the earlier wake lock held (goal time, up to 2 hours). **Read.**
- **Suggested fix:** Call `releaseAwake()` before returning.
- **Business logic:** no

## #35 The preferred-source list can miss an app
- **Location:** `health/HealthSync.kt:465-478` (`recentSources`)
- **Severity:** low
- **Plain English:** A newly added fitness band may not be offered as the preferred source.
- **Details:** It reads only the first 1,000 records of 30 days, oldest first. **Read.**
- **Suggested fix:** Read newest first, or go through all pages.
- **Business logic:** no

## #36 Half-filled forms are lost when the phone turns
- **Location:** `ui/profile/ProfileScreen.kt:78`; `ui/exercises/ExercisesScreen.kt:335, 362, 462, 466`; `ui/profile/HealthScreen.kt:155`
- **Severity:** low
- **Plain English:** Rotating the phone while entering your weight closes the form and loses what you typed.
- **Details:** Plain `remember`. `BodyScreen` already keeps the same form with `rememberSaveable` and `MeasurementSaver`. **Read.**
- **Suggested fix:** Use `rememberSaveable` in the same way.
- **Business logic:** no

## #37 Input fields that accept bad values
- **Location:** `ui/workout/Sheets.kt:77-87`; `ui/profile/SettingsScreen.kt:428`; `ui/profile/CloudSyncScreen.kt:240-252`; `ui/workout/TargetsSheet.kt:61, 127`
- **Severity:** low
- **Plain English:** A few boxes take values that freeze the app or slowly change your settings.
- **Details:** All **read**:
  1. The plate calculator adds one item per plate with no limit, so a target like 10000000 hangs the app.
  2. Bar weight accepts a negative number.
  3. Cloud connect reads the address again after testing it; changing it to `http://` in that moment fails the `require` in `connect` and crashes.
  4. In lbs, saving rep targets untouched turns 2.5 kg into 2.4993 kg. `MachineForm` already guards against this.
- **Suggested fix:** Cap the target; require 0 or more; copy the address and token when the button is tapped; keep the stored value if the text wasn't changed.
- **Business logic:** no

## #38 Problems for screen-reader users
- **Location:** `ui/components/Toast.kt` (`ToastCard`); `ui/workout/WorkoutHome.kt:408-430`; `ui/workout/ExerciseBlock.kt:1129`
- **Severity:** low
- **Plain English:** Someone using TalkBack isn't told about messages or which days they trained.
- **Details:** Toasts have no `liveRegion`, and trained days differ only by colour and shape (**read**). The number fields' `contentDescription` may hide their value (**unconfirmed**).
- **Suggested fix:** Add `liveRegion = Polite` and a description such as "Monday, trained". Check the number fields on the phone.
- **Business logic:** no

## #39 Sticky notes and rows inside exercise blocks
- **Location:** `ui/workout/ExerciseBlock.kt:292-293, 318-320`
- **Severity:** low
- **Plain English:** If an exercise is in a workout twice, editing its note in one place can undo the edit in the other.
- **Details:** The note is read once per block and never again (**read**). Each block also starts its own query for steps and machines, so those rows may flicker while scrolling (**unconfirmed**).
- **Suggested fix:** Take in outside changes when the field isn't being edited; load steps and machines once in the editor and pass them down.
- **Business logic:** no

## #40 Website: stale names, chart width and time zone
- **Location:** `cloud/web/src/main.tsx:97-110`, `cloud/web/src/pages/Overview.tsx:42`, `cloud/web/src/charts.tsx:8-19, 43`, `cloud/web/src/format.ts`
- **Severity:** low
- **Plain English:** The website can show "Unknown exercise" for something just added until you reload it.
- **Details:** Exercises, machines and settings load once per page load. A chart first drawn empty never measures its width and stays 640 px wide. History and Overview use the browser's time zone, while Health uses the phone's. **Read**, not run in a browser.
- **Suggested fix:** Load again on focus; always render the measured wrapper; pass `meta.timezone` to the date helpers.
- **Business logic:** no

## #41 Small updater and changelog problems
- **Location:** `update/Updater.kt:170-203`; `data/Updates.kt:98-108`; `ui/profile/AboutSheets.kt:85, 112`
- **Severity:** low
- **Plain English:** Publishing a test version could crash the changelog page.
- **Details:** `v1.2.3-beta` and `v1.2.3` get the same list key, which crashes a `LazyColumn`; no such release exists today. The saved changelog is read on the main thread. A failed install session is never abandoned. All **read**. `USER_ACTION_NOT_REQUIRED` probably does nothing without its permission (**unconfirmed**).
- **Suggested fix:** Leave out prereleases; load on IO; call `abandonSession` on failure; remove the unused flag. Don't add the permission: a silent update could stop a live workout.
- **Business logic:** no

## #42 Release and ship script edge cases
- **Location:** `scripts/ship.sh` (last block); `.github/workflows/release.yml` (`updater`); `e2e/ci-wait-for-apks.sh:11-20`; `.github/workflows/e2e.yml:75`
- **Severity:** low
- **Plain English:** Work committed while a change is being shipped can be deleted from the computer.
- **Details:** All **read**:
  1. `ship.sh` runs `git branch -D` after waiting minutes, even if the branch has new commits by then. They can only be found through the reflog.
  2. `release.sh --publish --draft` leaves a red run: test 23 waits 25 minutes for a "latest" release that a draft never becomes.
  3. The updater's `tests: '23'` sets `FULL`, so the unit and cloud tests run a second time.
- **Suggested fix:** Delete the branch only if it's still at `$sha`; skip `updater` for drafts; skip `unit` and `cloud` when `inputs.tests == '23'`.
- **Business logic:** no

## #43 Two overlapping design skills for agents
- **Location:** `.claude/skills/material-expressive-skill/`, `.claude/skills/m3-expressive-compose/`
- **Severity:** low
- **Plain English:** AI helpers get two sets of design instructions that disagree, which wastes effort and invites mistakes.
- **Details:** `material-expressive-skill` (148 KB) is general advice with Flutter, web and Wear OS guides this app can't use, and it recommends material3 1.5.0. The project pins `1.5.0-beta01`. `m3-expressive-compose` (92 KB) fits the app but says it was checked against beta02 and gives no rule for beta01 in SKILL.md, though its `api-status.md` says the two betas have the same opt-ins. Its "don't add opt-ins" rule is beside the point: `app/build.gradle.kts:85` opts in for the whole app.
- **Suggested fix:** Delete `material-expressive-skill`. In the other, say beta01 is fine and that opt-ins are global.
- **Business logic:** no

## #44 Agent rules that could be enforced or cut
- **Location:** `CLAUDE.md`; `app/src/test/java/app/stronger/SourceRulesTest.kt`; `.claude/skills/stronger-data/SKILL.md:4`; `e2e/README.md:182`; `docs/release-signing.md:3`
- **Severity:** low
- **Plain English:** Some instructions rely on an AI remembering them when the computer could check them.
- **Details and fix:**
  - *Icons by name:* a wildcard import passes locally and fails only on GitHub's `-PslimIcons` build. Add it to `SourceRulesTest`, then cut the line from CLAUDE.md.
  - *`TextInputSheet` line:* already enforced by `SourceRulesTest`, whose message explains the fix. Cut it.
  - *Adding a cloud column:* the longest note in CLAUDE.md, needed rarely and partly checked by `cloud/test/schema.test.ts`. Move the steps into that test's failure message or a `cloud/README.md`, and leave one line.
  - *Version number:* `docs/release-signing.md` says only `release.sh` may change it, as merging a change releases it. Add a check that fails pull requests touching `versionName`.
  - *Confirm before changing data:* SKILL.md pre-approves every `stronger.py` command, `edit --apply` and `undo --force` included, so "only after they confirm" is only text. Allow the read commands only.
  - *Stale:* `e2e/README.md` says the workflow disables animations; only `run.sh` does. `docs/release-signing.md` says releases are built on `arch`; they also come from GitHub.
- **Business logic:** the `stronger-data` change adds a permission prompt: ask first

## #45 Unused and repeated code
- **Location:** see the list
- **Severity:** low
- **Plain English:** Leftover code makes the project a little harder to work on; it does no harm to the app.
- **Details:** Checked with `rg`:
  - `e2e/lib.sh:349-386`: `expect_contains`, `expect_file_contains`, `expect_json`, `expect_screen` have no callers (`e2e/README.md:140` lists them). Same for `on_screen` in `e2e/lib-cloud.sh:67`.
  - `gradle/libs.versions.toml:34` (`ui-tooling-preview`) is unused. `debugImplementation(ui.tooling)` in `app/build.gradle.kts:148` serves no `@Preview`.
  - `data/Repository.kt`: `getProgression` and `unassignedWorkouts` are used only by tests.
  - `cloud/web/src/style.css`: unused `.display-m .display-s .headline-l .label-l .label-s .emph .page-title .outlined .clickable`.
  - Repeated: `screen_has` in e2e flows 10 and 11; looking up an app's name in `BandCard` and `SettingsScreen`; `SetType.isWorking()` rewritten in `ExerciseBlock.kt:398` and `StepRow.kt:105`.
  - Very long files: `ExerciseBlock.kt` (1,174 lines), `SessionEditor.kt` (1,047), `CloudSync.kt` (966, where the encoding, applying and service parts would split cleanly).
  - Dates and decimals: `ui/profile/ProfileScreen.kt:201` always shows month/day, and `ui/profile/BandCard.kt:105, 113` uses the phone's decimal mark while the rest of the app uses a point.
- **Suggested fix:** Delete the unused parts, share the repeated ones, and split files only when working in them anyway.
- **Business logic:** no

---

## Not covered

- **Nothing was run on a phone, an emulator or the live server.** Screen problems (#9, #20, #36–#39) come from reading the code.
- **The user's real data** wasn't looked at, so how often each issue has already happened is unknown.
- **Only skimmed:** most test bodies (only some were checked for tests that can't fail), the Maestro flows in `e2e/flows` and `e2e/shared`, `e2e/seed.py` and `e2e/seeds/`, most reference files in the two Material skills, and older `CHANGELOG.md` entries.
- **Not checked:** known vulnerabilities in dependencies, the contents of `package-lock.json` and the Gradle wrapper, battery use and memory measurements, and colour contrast.
- **Secrets:** git history was searched for secret-looking file names and token patterns and none turned up, but no dedicated scanner was run.
- **One product question, not counted as an issue:** after a rest-paused set such as 8+1+3, next time's suggestion is 12, and ticking it logs 12 reps straight, which can set a record (`data/SessionOps.kt:160-165, 417`). It may be deliberate; ask the user.
