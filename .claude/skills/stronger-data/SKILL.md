---
name: stronger-data
description: Read the user's own workout and health data from the Stronger app's cloud copy (workouts, sets, exercise progress, PRs, body weight and measurements, steps, sleep, heart rate, HRV, SpO2, calories, other apps' workouts), and add, change or delete their workouts, sets, exercises, progressions, templates and measurements. Use whenever the user asks about their training, progress, records, body weight, sleep, steps, heart rate or health trends, wants advice based on them, or asks to log, fix or remove workout data.
# Reads and dry runs only: saving or undoing a change must ask every time (.claude/settings.json makes it).
allowed-tools:
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py status:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py fetch:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py summary:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py workouts:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py workout:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py exercise:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py exercises:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py prs:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py weekly:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py health:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py sleep:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py night:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py body:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py schema:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py query:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py edits:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py edit --dry-run:*)
  - Bash(python3 .claude/skills/stronger-data/scripts/stronger.py undo --dry-run:*)
---

# Stronger data

All data comes from one script. Run it from the repo root.

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py <command> [options]
```

It downloads the cloud copy into a local read-only SQLite file when the copy is older than 15 minutes, so just run commands; never fetch by hand and never call the cloud API, `curl` or `wrangler` yourself (`cloud/.secrets` is denied in settings). Every command prints a compact plain-text table.

## Step 1: always start with `status`

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py status
```

It shows when the phone last synced, today's date in the user's time zone, row counts, and **how many days each health metric actually has data for**. Read it before answering: if a metric has few days, say so instead of drawing conclusions from it. If "Phone last synced" is more than a day ago, mention that the newest data may be missing (opening the app on the phone syncs it).

## Step 2: pick the command for the question

| The user asks about… | Command |
| --- | --- |
| How they're doing overall / a check-in | `summary` (last 30 days vs the 30 before; `--days 7`, `--days 90`) |
| Recent workouts, consistency, what they did | `workouts` (`--days 14`, `--limit 10`) |
| One workout in detail | `workout latest`, `workout 2026-11-30`, or `workout <id>` |
| Progress on a lift / exercise | `exercise "<name>"` (partial names and any word order work) |
| Which exercises they do, how often | `exercises` |
| Personal records | `prs` (`--days 30`) |
| Week-by-week trends (training + health together) | `weekly` (`--weeks 12`) |
| Steps, heart rate, HRV, SpO2, calories, distance | `health` (`--days 7`; add `--daily` for every day) |
| Sleep | `sleep` (`--days 14`); one night's stage timeline: `night [YYYY-MM-DD]` (default latest) |
| Body weight, body fat, tape measurements | `body`, or `body --kind WEIGHT` for every reading |
| Anything else | `schema`, then `query "SELECT …"` |

`--days N` always includes today (`--days 14` = today and the 13 days before). `exercise` shows the last 30 sessions (`--limit` to change) plus all-time bests. `weekly` weeks start on Monday; the current week is partial.

Options go after the command: `stronger.py health --days 7 --daily` (only that order runs without a permission prompt). Add `--format csv` or `--format json` to the table commands if you need to compute something from the output. `--refresh` forces a fresh download (only needed if the user says they just synced). With `--format csv` or `json` the output is the data alone: `exercise` gives one row per session with a `machine` column, and `health --daily` gives the days instead of the averages. A column name used twice in a `query` gets a suffix (`name`, `name_2`).

If `exercise` prints "matches N exercises" (exit code 2), rerun it with one exact name from the list. Same for `workout <date>` when there were two workouts that day: rerun with the id.

## Step 3: custom questions with SQL

Only when no command above answers it. Run `schema` first (it is authoritative; the column lists below may lag), then query the **views** (they already have local dates, names and units):

- `v_workouts`: one row per workout: `id, date, weekday, start_local, name, duration_min, exercises, working_sets, volume_kg, pr_sets, hr_avg, hr_max, notes` (`duration_min` leaves out time paused, `workouts.paused_ms`)
- `v_sets`: one row per set with `date, workout, exercise, step, body_part, tracking, type, weight_kg, reps, straight_reps, seconds, distance_km, rir, e1rm_kg, volume_kg, prs, machine, plates, e1rm_plates`
- `v_health`: one row per day: `date, steps, sleep_h, sleep_start, sleep_end, deep_min, light_min, rem_min, awake_min, resting_hr, hr_min, hr_avg, hr_max, hrv_ms, spo2, active_kcal, distance_km, exercise_minutes`
- `v_measurements`: `date, time_local, kind, value`
- `v_other_workouts`: workouts recorded by other apps: `date, start_local, duration_min, title, type_label`
- `v_progressions`: each exercise's progression steps, easiest first: `exercise, step_number, step, is_current, start_goal, advance_goal, is_archived, notes`

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py query "SELECT date, exercise, weight_kg, reps FROM v_sets WHERE exercise LIKE '%Squat%' AND type != 'WARMUP' ORDER BY date DESC" --limit 50
```

Queries run on a read-only connection; use SELECT or WITH. Dates are `YYYY-MM-DD` text in the user's time zone, so compare with strings: `WHERE date >= '2026-11-01'`.

## Changing data

`edit` adds, changes and deletes rows in the cloud copy; the phone picks the change up on its next sync (opening the app syncs). Whichever side changed a row last wins, so an edit made here beats an older change on the phone and gives way to a newer one.

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py edit --dry-run --note "log Saturday's run" --json '{"upserts": {...}, "deletes": {...}}'
```

- **Always dry-run first**, with `--dry-run` right after `edit` or `undo` (that form runs without a permission prompt). It prints every row that would change, old value → new value. Show the user that, and run it again with `--apply` in place of `--dry-run` only after they confirm, unless they spelled out the exact change themselves. Give every edit a `--note`. Saving and undoing always show a permission prompt: that is intended, so don't look for a way around it.
- If `--apply` ends without a reply from the cloud, the change may have been saved: check `edits` before trying again.
- **Tables and columns** are the raw tables (`schema` lists them), not the views: `exercises`, `progressions`, `machines`, `workouts`, `sets`, `templates`, `measurements`. Health tables (`health_days`, `health_sessions`) can't be edited; they come from the band and Health Connect. Measurements that came from Health Connect (`hc_id` set) can't be edited either: tell the user to change them in the app they came from.
- **Change a row**: give its `id` and only the columns that change: `{"upserts": {"sets": [{"id": 812, "weight_kg": 62.5}]}}`.
- **Add a row**: leave out `id`. New rows get negative ids. To add a workout with its sets in one edit, give the workout a `"_ref"` and point the sets' `workout_id` at `"@<ref>"`:
  `{"upserts": {"workouts": [{"_ref": "w", "name": "Legs", "started_at": "2026-12-12 18:30", "ended_at": "2026-12-12 19:25"}], "sets": [{"workout_id": "@w", "exercise_id": 14, "exercise_index": 0, "set_index": 0, "type": "NORMAL", "weight_kg": 80, "reps": 5}]}}`
  `exercise_index` is the exercise's position in the workout, `set_index` the set's position within it, both from 0. Look up exercise ids with `exercises` or `query`.
- **Delete**: `{"deletes": {"sets": [812, 813]}}`. Deleting a workout deletes its sets. An exercise, progression or machine that sets still use can't be deleted: archive it instead (`"is_archived": true`).
- **Times**: `*_at` columns take `"YYYY-MM-DD HH:MM"` (or a date) in the user's time zone, or epoch milliseconds.
- **Weights are kg** and distances km, whatever unit the user said: convert lbs (÷ 2.2046) before editing, and say so.
- **Plates**: a set done on a machine whose plates have no weights on them has a `machine_id` (from `machines`) and `plates`, and no `weight_kg` of its own: leave that out, the phone fills it in as plates × the machine's `plate_kg` when that's known. Setting `plate_kg` on a machine gives all its sets a weight.
- An exercise's `tracking` follows its `equipment`; set `equipment` and leave `tracking` out. Record trophies (`pr_mask`) are worked out again on the phone; don't set them.
- **Templates**: a template's `exercises` column is a JSON list of exercises in order (`exerciseId`, `note`, `restSeconds`, `supersetId`, `sets`). Templates can be split into sections (like Back and Biceps in a Pull template): an exercise in a section has `sectionKey` (any number, the same for every exercise in that section) and `sectionName`. Exercises with no `sectionKey` come first, then each section's exercises together, sections in the order they first appear. Keep a superset's exercises in one section. Pool templates (`is_pool`) don't have sections.
- A refused edit changes nothing and says why. Fix that and dry-run again.
- `edits` lists recent edits (`edits --id N` shows one in full). `undo N` puts back what edit N changed (`undo --dry-run N` first, then `undo N --apply`); it refuses if a row changed again since, unless `--force`, and always if something it would delete is now in use (sets logged to an added workout, exercise, machine or progression step).
- After `--apply` the local copy is dropped, so the next read downloads the changed data. The phone shows the change after it syncs: tell the user to open the app if they want it there now.

## What the data means

- **Units**: weights are kg, distance km (sets) or km in `v_health`, durations seconds (sets) or minutes (workouts), sleep hours. The app may display lbs, but everything here is kg. Body fat is %, tape measurements cm.
- **Set types**: `NORMAL`, `WARMUP`, `DROP`, `FAILURE`. Warm-ups don't count towards volume, PRs or working sets.
- **Working sets**: every set that isn't `WARMUP` (drop and failure sets count). `v_workouts.working_sets` uses the same rule.
- **Body parts**: `CHEST, BACK, SHOULDERS, ARMS, LEGS, CORE, FULL_BODY, CARDIO, OLYMPIC, OTHER`.
- **Tracking**: `WEIGHT_REPS` (weight × reps), `REPS` (bodyweight reps), `DURATION` (seconds), `DISTANCE_DURATION` (cardio).
- **e1rm_kg**: estimated one-rep max, Epley (`weight × (1 + reps/30)`), from straight reps only, and null for assisted lifts (their weight is the help given). **straight_reps** excludes rest-pause reps (`reps` includes them).
- **volume_kg**: weight × reps for weighted, non-warm-up sets; null for bodyweight, assisted, timed and cardio sets, and for plates of unknown weight.
- **prs**: which records the set broke when it was logged (weight, 1RM, volume, reps, duration, distance, least assist).
- **machine / plates**: a set on a machine with unmarked plates is counted in plates. Never compare plates with kg or with another machine's plates: records, e1RM and progress are per machine. `weight_kg` and `volume_kg` are null until the user has entered what a plate weighs there, so say that such sets are missing from volume.
- **goal / goal_kg**: what the set aimed for (reps or seconds, at that weight).
- **step**: the progression step (an easier or harder version of the exercise) the set was done at; null when the exercise has no progression or the set predates it. Compare progress within one step, since a harder step starts lower.
- **rir**: reps in reserve the user logged, when they did.
- **Sleep** belongs to the day the user woke up. `sleep_start`/`sleep_end` are local `MM-DD HH:MM`.
- **Today** is left out of the averages of steps, avg HR, active kcal, distance and exercise minutes, since the day isn't over (as in the app). Body `vs_30d`/`vs_90d` name the date of the reading compared with, which can be much older.
- **Missing today or last night**: data reaches the cloud only when the phone syncs (after changes, on opening the app, and every few hours). If the newest day is yesterday, say "the latest synced night/day is …", not that it didn't happen.
- **Measurement origin**: `stronger` = typed into the app, `health connect` = from a scale or another app.
- **Health days** come from Health Connect (phone plus a band through Gadgetbridge); a missing value means no data that day, not zero.
- **Workout heart rate** (`hr_avg`, `hr_max`) comes from the band during the workout; null when it wasn't worn.

## Answering

- Quote the actual numbers and dates you got, and say how many days of data a figure is based on when it's few.
- Prefer comparisons the script already makes (vs the previous period, vs 30/90 days ago) over your own arithmetic. If you must compute, use `query` with SQL rather than adding numbers in your head.
- Don't run more commands than the question needs: one or two usually answer it.
- For health advice, base it on the trends shown, flag gaps in the data, and suggest seeing a doctor for anything that looks medically concerning.
