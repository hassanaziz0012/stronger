# End-to-end test plan

Status: built. All 25 tests (the 24 below, plus 25, the second half of test 20) exist in `e2e/flows/` and `cloud/e2e/`, and run on GitHub ([E2E workflow](.github/workflows/e2e.yml)). How to run and write them: [e2e/README.md](e2e/README.md). This file is the plan they came from, written from an audit of the app, the cloud Worker, the web app and the release scripts at version 1.0.7.

The goal is a small set of tests that each act out something you really do with Stronger, from the outside, the way you would. They should break when the app breaks, and stay quiet when the code is merely rearranged.

- [The approach](#the-approach)
- [The tests](#the-tests)
- [Left out on purpose](#left-out-on-purpose)
- [Problems found during the audit](#problems-found-during-the-audit)

## The approach

**Drive the app from outside with [Maestro](https://docs.maestro.dev).** Maestro reads what's on screen and taps it. Each test is a short YAML file that says things like "tap *Finish*, expect *Workout complete*". The tests never touch Kotlin classes, so you can refactor freely. A test needs an update only when the words or steps on screen change.

**Run it on GitHub.** This repo is public, so GitHub's standard runners are free, and they can run an Android emulator. Nothing runs on your computer, which can't handle an emulator.

**Test the optimised build you ship.** Release builds are shrunk by R8, which can break things that work in a debug build. No test covers the shrunk build today.

**Start from realistic history.** Many features only appear after weeks of training. A small script will generate a Stronger backup file with dates relative to today, and tests will load it through the app's own Restore button. No test-only back door is needed in the app.

### Rules that keep the suite small

1. One test is one story. If it can't be explained in a sentence, split it or drop it.
2. Check results you'd notice (a saved workout, a trophy, a number), not layout, colours or exact wording of help text.
3. A new feature doesn't need a new test. Add one only if its failure would lose data or ruin a workout. Otherwise, add a step to the tour (test 19).
4. Aim to stay under about 25 tests. Adding one past that means removing one.
5. A test that fails at random gets fixed or deleted that week. A suite you ignore is worse than none.

### When each test runs

| Group | Tests | Runs on |
|---|---|---|
| Core | 1–9 | Every pull request, every push to `master`, and before a release |
| Features | 10–20 | Same as Core. If the run gets longer than about 15 minutes, move these to `master` and releases only |
| Cloud, no phone | 21–22 | Same as Core, in a separate job with no emulator |
| Release and nightly | 23–24 | 23 after a release is published, 24 nightly |

## The tests

Each test has a plain-English line for you, then a **Build** line for the agent who writes it.

### Core: your data and the main loop

**1. My first workout**
A brand new user logs one exercise and finishes. It proves the app installs, opens, saves and shows a workout, so a completely broken build never reaches your phone.
- **Build:** Fresh install. Start an empty workout, name it, add Bench Press (Barbell), enter 60 × 8, tick, Finish. Expect "Workout complete" and 1 set, then the workout in History with 60 × 8. Force-stop, reopen, and check it's still there.

**2. Beating last time**
You repeat a lift, see last time's numbers, and beat them. It checks the "Previous" column, auto-fill and the trophy together, which are the reasons to use the app at all.
- **Build:** Seeded history with a bench best of 100 kg × 5 as the latest session. Check Previous shows 100 × 5. Tick a blank set and check it fills in. Log 102.5 × 5 and finish. Expect "New records!", and the new best on the exercise's Records tab.

**3. The phone kills the app mid-workout**
Android closes the app halfway through a session and you reopen it. It makes sure you never lose a workout in the gym, which is the worst thing this app could do.
- **Build:** Tick two sets, type numbers into a third without ticking, then `killApp` and relaunch. Expect the resume card, all three sets as left, and the rest timer still counting. Finish, and check History has exactly one copy with the two ticked sets.

**4. A messy real workout**
You delete a set, undo it, swap an exercise, reorder, make a superset and leave a set unticked. It tests the edits you make mid-session in combination, where bugs hide, and checks that only what you did gets saved.
- **Build:** Three exercises. Delete a set and Undo. Replace one exercise. Use "Move down". Superset two. Add a note. Leave one set unticked. Check that ticking the first superset member doesn't start a rest and the last one does. Finish, then check order, sets, note and superset in the workout's detail, and that the unticked set is missing.

**5. The life of a template**
You build a routine with sections, train from it, and save today's numbers back into it. It protects your routines from being scrambled or overwritten.
- **Build:** Create a template with two sections and an exercise in each. Start it and check the sections show. Log sets, finish, and tap "Update template with today's sets". Reopen it and check the new numbers and both sections. Duplicate it, delete the copy, and check the original remains.

**6. Fixing an old mistake**
You correct a typo in a past workout, and later trophies fix themselves. It makes sure one wrong number can't block your real records forever.
- **Build:** Seed bench 100 kg, then a typo of 225 kg, then 105 kg, oldest first, with trophies set to match. The 105 kg workout has no weight record. Edit the typo to 22.5 and save. Expect the 105 kg workout to show a weight record. Then delete a workout and check it's gone from History, the calendar and the exercise's history.

**7. Moving to a new phone**
You back up, wipe the app, and restore. It proves the backup file really works before the day you need it.
- **Build:** Load the seed, add one workout, and "Back up" to Downloads through Android's file picker. Clear the app, restore the file, and check workout, template and exercise counts, the newest workout, body weight, a progression step and the kg/lbs setting. Also check that restoring during a live workout is refused and leaves that workout alone.

**8. Updating the app keeps everything**
The last released version is installed and used, then the new build goes on top. It catches an update that crashes or damages the real data on your phone.
- **Build:** Download the latest GitHub release APK. Re-sign it and the new release build with the same throwaway key. Install the old one, restore the seed, and leave a workout in progress. Install the new one with `adb install -r`. Check the live workout resumes, counts match, and a new workout can be finished. Use the real `app.stronger` build here, not the test build.

**9. Phone to cloud and back**
A workout logged on the phone reaches the server, and a change made on the server reaches the phone. It checks the real app against the real server code, which have only ever been tested separately against stand-ins.
- **Build:** Run the Worker locally in the same job. Connect in Settings, finish a workout, and check `/api/workouts` returns it. Change one of its sets through `/api/edit`, tap "Sync now", and check the phone shows the new number and corrected trophies. Delete the workout on the phone and check it goes from the server.

### Features: things that would annoy you in the gym

**10. Rest timer and lock-screen buttons**
You tick a set, then control the rest from the notification without opening the app. It covers the part you use most between sets, which has no tests at all today.
- **Build:** Set the default rest to a short time. Tick a set, open the notification shade, and check "Resting". Use +15 s, then Skip. Use "Complete set" and check the next set is ticked in the app. Let one rest run out and expect "Rest over". Check the notification goes away after finishing.

**11. Timing a plank**
You time a hold, pause it and finish it. It makes sure timed exercises record the time you held, since you can't easily re-enter it afterwards.
- **Build:** Settings: countdown 0, grace 0. Plank with no goal. Start the timer, pause, check the time stands still, resume, Done. Expect a ticked set with a plausible time (a range, not an exact second) and the rest timer running.

**12. The app tells me to add weight**
After hitting the top of your rep range, the next workout suggests a heavier weight. It tests the coaching feature across two sessions, where a wrong number would quietly misguide your training.
- **Build:** Seed an exercise with a range of 8–12 and last time 3 × 12 at 60 kg. Check "Ready to progress" and a suggestion of 62.5 × 8. Log 62.5 × 8 on all sets and finish. Start again and expect 62.5 × 9.

**13. Pool workouts**
You start from a big exercise list and the app picks a few. It checks that shuffling and swapping never gives duplicates or the wrong number of exercises.
- **Build:** Pool of six, drawing three. Draw and start, and expect three different exercises and "3 left in pool". Reshuffle and expect three again. Swap one, then draw another and expect four. Tick a set and check Reshuffle is gone. Finish and update the pool. Never check *which* exercises were drawn.

**14. Moving up a progression**
You move from an easier version of an exercise to a harder one. It checks that the new step starts fresh, so a harder variation doesn't look like you got weaker.
- **Build:** Add two steps to an exercise, the second with "Start at" 5. Log the first step and finish. Switch to the second in the next workout and check it suggests 5, not the old numbers. Finish, and check each step's history is separate on the exercise page.

**15. My own exercise**
You create a custom exercise, use it, then delete it. It checks that old workouts keep their names and numbers after an exercise is removed.
- **Build:** Create "Cable Zebra Fly" and check it guesses Cable and Chest. Find it by search and by body-part filter. Log it, then delete it. Check it's gone from the list and the picker but still named in History.

**16. Switching to pounds**
You flip to lbs and back, and log your body weight. It makes sure your real numbers never drift or get mislabelled, because everything is stored in kg underneath.
- **Build:** Seeded history. Switch to lbs and check a known workout (100 kg shows as 220.46), the body page and the plate calculator (45 lb bar). Log a set of 225 lbs and a body weight in lbs. Switch back and check the originals are exactly as before.

**17. "Did you mean 22.5?"**
You type 225 instead of 22.5 and the app asks before saving. It keeps the safety net against impossible records working, and checks it doesn't nag about normal progress.
- **Build:** Seed a best of 20 kg. Log 225, finish, and expect "Is this set right?". Choose "Fix them", correct it to 22.5, finish, and expect no question this time.

**18. Smart suggestions on the home screen**
With weeks of history loaded, the home screen says what to train next and what you've been skipping. These cards only show up with real history, so they could vanish without anyone noticing.
- **Build:** Seed a steady Push/Pull rotation and no legs for 11 days with at least three workouts since. Expect "Up next" on the right template and a "No legs in 11 days" card. Dismiss the card, relaunch, and check it stays away.

**19. The grand tour**
The test opens every screen with a full history loaded and checks that nothing crashes. It's the cheapest wide net, and the place to add a step when you add a screen.
- **Build:** Big seed of about 300 workouts. Visit each tab, a workout, an exercise's three tabs, Body, Settings, Cloud sync, About and the plate calculator. Rotate once and use dark mode once. Save a screenshot of each screen as a build artifact. Fail on any crash in logcat. Don't compare screenshots.

**20. Gym with no signal**
The server fails halfway through a sync, then comes back. It checks that nothing is lost or doubled when your connection is bad.
- **Build:** Put a tiny proxy in front of the local Worker that can return errors for `POST /api/sync` on demand. Fail the first sync of a finished workout, check the app shows the failure and the workout is safe, then recover and expect one copy on the server. Also cover a cloud edit that arrives just before the upload fails: after recovery, trophies must match the edit. The second part is its own file, `25-gym-no-signal-cloud-edit.sh`. It failed until [problem 1](#problems-found-during-the-audit) was fixed.

### Cloud: no phone needed

**21. The website shows my training**
You sign in to the web app and browse your data. Its pages have no tests today, so a bad deploy could leave a blank page without you knowing.
- **Build:** Playwright against the built web app served by the local Worker, filled through `/api/sync` with more than 30 workouts. A wrong token is refused and the read token works. Open every page, check a known workout, total and exercise, use "Load older workouts", reload a deep link, and sign out. Fail on any browser console error.

**22. Claude edits my workout, then undoes it**
The stronger-data skill adds and fixes a workout, then takes it back. It makes sure an AI edit can always be previewed and reversed.
- **Build:** Run the real `stronger.py` against the local Worker. A dry run changes nothing. `--apply` changes the workout. `undo` restores the exact original. The read-only token is refused for edits.

### Release and nightly

**23. The in-app updater really updates**
After each release, the previous version finds the new one, downloads it and installs it. This is the only way your phone gets updates, and if it breaks, the app can't deliver its own fix.
- **Build:** Runs after publishing, with real APKs and no re-signing. Install the previous release, allow it to install apps, and restore the seed. Tap "Check for updates", confirm Android's prompt, and check the version changed and the data is intact. It uses GitHub's public API, so retry if rate-limited.

**24. Health Connect**
A finished workout and a weigh-in show up in Android's Health Connect. It guards a link to outside software that can change without warning.
- **Build:** Emulator with Android 14 or newer. Connect in Settings, finish a workout, log a body weight, and look for both in Health Connect's own screens. Delete the workout and check it goes. This one relies on system screens, so it runs nightly and never blocks a merge.

## Left out on purpose

| Not testing | Why |
|---|---|
| "Still training?" and the daily reminder | They need long waits or a faked clock. Low harm if they break |
| Monthly recap and "when you lift best" | Only shown at the start of a month, and needs months of data. The existing calculation tests cover the maths |
| Drag-and-drop reordering | Unreliable to automate. "Move up / Move down" gives the same result and is in test 4 |
| Sound, vibration, Live Update look, animations | An emulator can't judge them. Check on the Pixel |
| Imported sleep, steps and heart rate | Needs a separate helper app to write fake health data. Consider it only if this breaks in practice |
| Pixel-perfect screenshots | They break on every design change |

**The existing unit tests:** leave them alone for now. They already run in `scripts/check.sh`, and the ones for database upgrades, sync and records protect your data. Once this suite has been steady for a few weeks, tests that only repeat a story here are fair to delete.

## Problems found during the audit

Found by reading the code. All four are fixed.

1. **Trophies can stay wrong after a cloud edit (bug).** *Fixed: the follow-up now runs right after the pull, before the upload. Test 25 reproduced it.* If the phone receives a cloud edit and the upload right after it fails, the edit is kept but trophies are never recalculated and Health Connect isn't told. The follow-up in `CloudSync.sync()` ([CloudSync.kt:582](app/src/main/java/app/stronger/data/CloudSync.kt)) runs only if the whole sync succeeds, and the next sync forgets it was needed. Test 20 covers this.
2. **`scripts/ship.sh` merges straight away.** *Fixed: it waits for the E2E workflow.* It opens the pull request and merges it in the same run, so tests on GitHub would finish too late to stop anything. It needs to wait for the checks first.
3. **A release doesn't wait for GitHub's tests either.** *Fixed: `release.sh --publish` waits for the commit's run, and `release.yml` runs the tests itself.* `scripts/release.sh --publish` from your computer publishes directly, and `release.yml` runs only unit tests. Both should require a passing end-to-end run on that commit.
4. **Weight and reps boxes have no labels.** *Fixed.* Tests can't tell them apart, and neither can a screen reader. Adding labels fixes both.
