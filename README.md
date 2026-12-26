# Stronger

A workout tracker for Android in the spirit of Strong, built with Jetpack Compose and Material 3 Expressive so it feels at home on a Pixel: wallpaper colours (Material You), expressive springs and shapes, and Google Sans Flex type.

[![Watch the Stronger video (3:40)](docs/video-thumb.jpg)](https://stronger.hassandev.me/#watch)

## Features

**Workout**
- Start an empty workout or one from a template; resume a workout in progress from anywhere, even after the app is killed.
- Weekly goal ring, a 7-day strip and a week streak.
- One reminder, half an hour before you usually train, only on days when skipping would break your weekly goal or week streak.
- "Up next": the template your rotation says comes next is listed first, and the info button beside "Templates" explains how that's worked out. Template cards show how long each usually takes.
- A recap of last month (workouts, time, volume, records, biggest est. 1RM gains, body-weight change) for the first week of each month. Once there are a few months of history it adds when you lift best: after 7h+ sleep or shorter nights, and at which time of day (each workout's strength against each exercise's usual, only when the gap is 3% or more).
- Muscle balance watch: when a body part you train has gone 9+ days without while you did 3+ other workouts, a card says so ("No legs in 11 days") with working sets per body part over the last 4 weeks. Pools draw an exercise for that body part first until you train it.
- An empty workout you didn't rename is saved by what you trained ("Back & Arms", "Upper Body", "Full Body") instead of "Evening Workout".
- Pools: a template that holds a big list of exercises and draws a few each time (you pick how many, the default is saved per pool). The draw goes round body parts and favours exercises you haven't done lately from that pool, in random order. During the workout: reshuffle before your first set, swap any exercise for another from the pool, or draw another. Finishing offers to update the pool with today's sets.
- Templates: create, edit, duplicate, delete, preview before starting. Save any past workout as a template, or update a template with today's sets when you finish.

**Live workout**
- Per set: weight × reps, reps only, time, or distance + time, depending on the exercise category. Assisted/weighted bodyweight show −kg/+kg.
- Count plates: for a machine with no weights written on its plates, choose "Count plates" in the exercise's menu, name the machine once, and log "7 plates × 10". Previous sets, records, est. 1RM, targets and plateau checks then go by plates on that machine, apart from your sets in kg and from other machines. If you ever find out what a plate weighs, enter it: every set done there, past ones too, shows its kg and counts towards volume. Until then those sets stay out of volume totals.
- "Previous" column with last time's matching set (warm-ups pair with warm-ups). Tap it to copy; blank fields are filled from it when you tick the set (after a rest-paused set, with the reps before the first pause). An exercise added during a workout starts with as many sets as last time.
- Set types: warm-up, drop set, failure. Swipe a set left to delete it (Undo brings it back).
- Rest timer starts automatically when you complete a set (per-exercise or default rest, off per exercise). ±15 s and skip in-app and from the notification.
- Supersets (rest starts after the last exercise in the round), exercise notes (one-time for this workout, or sticky so they show every time; past notes appear in the exercise history), reorder, replace, remove. Hold an exercise's name and drag it anywhere, in the live workout, a template or a past workout, including into another section; while you drag, only the names show, so the whole workout fits on the screen.
- Live PR detection: a trophy appears on the set the moment you beat a record. Before you lift, an outlined trophy marks sets whose numbers would set one, and "+1 rep" marks sets one rep short of one.
- Typo check: finishing with a set far beyond your best (225 kg for 22.5, 100 reps for 10) asks whether it's right before it becomes an unbeatable record. Editing or deleting an old workout re-awards trophies on the workouts after it.
- Estimated finish time ("done ~7:40 PM") from your usual pace per set, in the workout header and notification.
- Forgot to finish? After 20 minutes with no set ticked (an hour if none has been) you get a "Still training?" notification, and a workout finished more than 10 minutes after its last set ends one rest after that set. Once every set is ticked, the workout ends at the last one however late you finish, and the Done page says when the duration was cut back.
- Effort: after ticking a working set, a "Reps left?" row asks for reps in reserve (0–4+), with a guess from your best est. 1RM marked "~". Only tapped answers are saved; change them from the set-number menu, or turn the question off in Settings. Easy sets (3+ in reserve) make targets jump twice as far, and effort counts towards plateau detection, so a lift that's getting harder shows up before the numbers drop.
- Rep targets (double progression): give an exercise a rep range and each working set suggests last time's weight with one more rep; once every set reaches the top, the weight goes up (2.5 kg / 5 lb by default, or your own step) and reps reset. Assisted exercises take assistance off instead. Targets replace stale template numbers.
- "Ready to progress" badge: an exercise earns it when every working set meets its goal (the top of the rep range, the reps a template started the set with, or the time a duration set's timer ran to), and keeps it until a session falls short again, which the first heavier or longer one usually does.
- Pause the workout to go and do something else (top bar or notification) and resume later: the time in between doesn't count towards its duration. Ticking a set, or starting a timer, resumes it too.
- Set timer for duration sets: counts up to the time typed into the set (else last time's), with a tick and a short buzz where last time ended. Open it full screen for a clock you can read from the floor, inside a ring that fills towards the goal.
- Ongoing notification, promoted to an Android 16 Live Update, with rest progress, "up next", ±15 s, skip and "Complete set". Vibration and sound when rest is over; the sound ducks music instead of pausing it.
- Keeps the screen on while a workout is open (setting).
- Focus metrics: pick per exercise what to watch (volume total/best set/average, top weight, best est. 1RM, total/most/average reps, total/longest/average time, distance), shown as chips beside the exercise in live workouts, workout history and the exercise page, with the % change since last session. Warm-ups don't count. Defaults to volume (reps for bodyweight/assisted, time for timed, distance for cardio).
- Finishing shows a celebration screen with duration, volume, sets and new records.

**Exercises**
- 155 built-in exercises, named like Strong's ("Bench Press (Barbell)"), plus your own custom ones.
- New exercises fill in their body part and category from the name, offline and by fixed rules: the category from obvious words (Cable, Dumbbell, Smith…), the body part from exercises sharing a word ("Cable Fly" → Chest). Correcting a guess teaches it the new word for next time.
- Search, body-part filters, sort by name, frequency or recency, A–Z headers.
- Exercise page: progress chart (est. 1RM, max weight, volume; reps or time for other categories), full history, records and a rep-records table.
- Plateau detection: each exercise shows whether it's progressing, stalled (no new best in 3+ sessions) or going backwards, with what to try, plus the rep targets and next session's sets. When several lifts stall at once, the Workout tab suggests a deload week.

**History & profile**
- Month calendar of workout days and month-grouped workout cards with best sets and PR counts.
- Workout detail with every set and its 1RM; edit, delete, "do it again" or save as template.
- Profile: all-time totals, workouts-per-week chart against your goal, recent records, plate calculator.

**Body and health**
- Body weight with a smoothed trend (so daily swings don't mislead) and 7/30/90-day changes, plus body fat and tape measurements (waist, chest, arms, …) in cm or inches.
- Health Connect: finished workouts are written as exercise sessions (strength, calisthenics or the cardio type), body weight and body fat go both ways, and edits and deletes follow. Weight from scales and other apps comes in, including deletions. The profile shows the last week's cardio against 150 minutes (a session two apps recorded counts once), and today's steps, sleep and heart figures against the week before. Tap that card for the health history: pick a metric (sleep, steps, resting heart rate, HRV, heart rate, SpO2, active calories, distance) and 30 days, 90 days or a year for its daily average, change against the period before and a trend chart, then every day below, newest first; tap a day for its full breakdown (with the night's sleep timeline: which stage you were in, hour by hour; tap or drag it for exact times) and other apps' workouts. Steps, resting heart rate, sleep and other apps' workouts are also stored per day (two years back on first connect, then the last two weeks refreshed on each open and every few hours in the background), so they sync to the cloud. Heart rate (daily range and during each workout), SpO2, HRV, active calories, distance and sleep stages come in too, and when several apps write the same data a band's or watch's app (e.g. Gadgetbridge for a Huawei band) is preferred over the phone's estimates (Settings → Preferred source).

**Data**
- Back up everything (including measurements and health history) to a JSON file and restore it on any phone.
- kg or lbs (stored internally as kg), default rest, weekly goal, bar weight and available plates.
- Cloud sync: mirror everything to your own Stronger server (a Cloudflare Worker over D1) and browse it in a Material 3 web app (including a Health page for steps, sleep, resting heart rate and other apps' workouts). It syncs by itself a few seconds after any change, on opening the app and every few hours, sending only the rows that changed. Workouts, sets, exercises, progressions, machines, templates and measurements sync both ways: changes made in the cloud (by Claude, through the stronger-data skill) come down to the phone, and the newest change of a row wins; see `cloud/`. Connecting a phone with fewer workouts than the cloud asks before replacing the cloud copy.

**About and updates** (Settings → About)
- About Stronger, with a link to stronger.hassandev.me, and the app's version at the bottom of Settings.
- Changelog: each version's notes from this repo's GitHub releases (saved for offline viewing). `scripts/release.sh --publish` writes them to `CHANGELOG.md` and the release.
- Looks for a new version once a day, when you open it, and offers it with its changelog (never during a workout). "Later" asks again the next day.
- Check for updates: if a newer GitHub release exists, its APK downloads in the background (progress in the row and a notification, so you can keep using the app), is checked to be Stronger, newer and signed with the same key, then handed to Android, which asks you to confirm the install. APKs are only taken from this repo's releases over https.

## Build

Requires JDK 21 and the Android SDK (compileSdk 37). The phone needs Android 13+.

```bash
scripts/check.sh                                   # schema guard, unit tests, debug build
./gradlew assembleRelease --no-daemon              # release APK
adb install -r app/build/outputs/apk/release/app-release.apk
```

Low-memory settings (`--no-daemon`, 2 workers, 1.5 GB heap) are in `gradle.properties`; point Gradle at JDK 21 with `org.gradle.java.home` in `~/.gradle/gradle.properties` if it isn't the default. The release build is signed with the debug key so it installs locally, unless a gitignored `keystore.properties` exists, in which case it uses that release key.

## Layout

```
app/src/main/java/app/stronger/
  data/      Room entities + DAOs, repository, the live workout (ActiveWorkout), pure session edits
             and records (SessionOps), plates per machine (Machines), targets, plateaus and trends (Insights), settings (DataStore), and JSON backup
  health/    HealthSync (Health Connect read/write) and the privacy screen it links to
  service/   WorkoutService: foreground notification / Live Update and rest alerts
  ui/        Navigation, theme, formatting, charts and one package per tab
```

## Cloud

`cloud/` is the server: one Cloudflare Worker (`stronger-cloud`) with a D1 database (`stronger`) and the web app as static assets.

```
cloud/
  migrations/  D1 schema: a mirror of the Room tables in snake_case, plus meta (unit, weekly goal, wallpaper colour, timezone)
  worker/      POST /api/sync (phone writes), POST /api/edit and /api/undo (cloud edits), GET /api/changes (cloud edits the phone
               hasn't pulled), GET /api/* (reads; /api/export is every table at once), bearer-token auth
  web/         Preact + Vite web app, Material 3 with the phone's wallpaper colour
```

Three secrets: `SYNC_TOKEN` (the phone; reads and writes), `EDIT_TOKEN` (the stronger-data skill; reads, plus `/api/edit` and `/api/undo`, never `/api/sync`) and `READ_TOKEN` (the web app and anything else; read-only). Keep all three in `cloud/.secrets`.

```bash
cd cloud
npm install
npm run deploy                                    # build, apply migrations, deploy (needs CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID, or wrangler login)
gh workflow run deploy-cloud.yml --ref master     # the same on GitHub, from any machine or cloud session
npx wrangler secret put SYNC_TOKEN                # once, and again to rotate
npx wrangler secret put READ_TOKEN
npx wrangler secret put EDIT_TOKEN
npm run dev                                       # web app locally against the deployed API
```

On the phone: Settings → Cloud sync, enter the server address and the sync token. The phone keeps a manifest of what the server holds (`files/cloud_manifest.json`) and diffs against it, so a sync after a workout is a few dozen rows. If the server's row counts ever disagree with the phone, it re-uploads everything.

Two-way sync: every editable row has a change time, on the phone (`sync_stamps`, kept by SQLite triggers) and on the server (`row_versions`). A sync first pulls cloud edits newer than the phone's own change of each row (`/api/changes`, from a saved cursor), then pushes; the server keeps a pushed row unless a newer cloud edit the phone hasn't pulled is waiting for it. Cloud edits are logged in `edit_log` and can be undone. Health Connect tables stay one-way (phone to cloud). A reset upload is refused (409) while cloud edits wait that the phone hasn't pulled, so an old app can't wipe them.

## Fonts

`res/font/gsf_*.ttf` are static instances of [Google Sans Flex](https://github.com/google/fonts/tree/main/ofl/googlesansflex) (OFL), cut with fontTools at roundness 100 (display, headline, title large) and 50 (everything else), weights 400–800, subset to Latin:

```bash
fonttools varLib.instancer GoogleSansFlex.ttf wght=700 ROND=100 opsz=18 wdth=100 slnt=0 --static -o i.ttf
pyftsubset i.ttf --unicodes="U+0020-007E,U+00A0-024F,U+2010-2027,U+2030-205E,U+2190-21FF,U+2212,U+2022,U+20AC" --layout-features='*' --output-file=gsf_r100_w700.ttf
```

Static files are used because Compose didn't apply the variable font's axes on this device.

## Author

Built by [Hassan Aziz](https://hassandev.me).
