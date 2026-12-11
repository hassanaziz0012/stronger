---
name: stronger-data
description: Read the user's own workout and health data from the Stronger app's cloud copy (workouts, sets, exercise progress, PRs, body weight and measurements, steps, sleep, heart rate, HRV, SpO2, calories, other apps' workouts). Use whenever the user asks about their training, progress, records, body weight, sleep, steps, heart rate or health trends, or wants advice based on them.
allowed-tools: Bash(python3 .claude/skills/stronger-data/scripts/stronger.py:*)
---

# Stronger data

All data comes from one script. Run it from the repo root (`/home/hassan/Desktop/programming/stronger`); if the shell is elsewhere, use the absolute path `/home/hassan/Desktop/programming/stronger/.claude/skills/stronger-data/scripts/stronger.py`.

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py <command> [options]
```

It downloads the cloud copy into a local read-only SQLite file when the copy is older than 15 minutes, so just run commands; never fetch by hand and never call the cloud API or `wrangler` yourself (`cloud/.secrets` is denied in settings). Every command prints a compact plain-text table.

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

Options go after the command: `stronger.py health --days 7 --daily`. Add `--format csv` or `--format json` to the table commands if you need to compute something from the output. `--refresh` forces a fresh download (only needed if the user says they just synced).

If `exercise` prints "matches N exercises" (exit code 2), rerun it with one exact name from the list. Same for `workout <date>` when there were two workouts that day: rerun with the id.

## Step 3: custom questions with SQL

Only when no command above answers it. Run `schema` first (it is authoritative; the column lists below may lag), then query the **views** (they already have local dates, names and units):

- `v_workouts`: one row per workout: `id, date, weekday, start_local, name, duration_min, exercises, working_sets, volume_kg, pr_sets, hr_avg, hr_max, notes`
- `v_sets`: one row per set with `date, workout, exercise, step, body_part, tracking, type, weight_kg, reps, straight_reps, seconds, distance_km, rir, e1rm_kg, volume_kg, prs`
- `v_health`: one row per day: `date, steps, sleep_h, sleep_start, sleep_end, deep_min, light_min, rem_min, awake_min, resting_hr, hr_min, hr_avg, hr_max, hrv_ms, spo2, active_kcal, distance_km, exercise_minutes`
- `v_measurements`: `date, time_local, kind, value`
- `v_other_workouts`: workouts recorded by other apps: `date, start_local, duration_min, title, type_label`
- `v_progressions`: each exercise's progression steps, easiest first: `exercise, step_number, step, is_current, start_goal, advance_goal, is_archived, notes`

```bash
python3 .claude/skills/stronger-data/scripts/stronger.py query "SELECT date, exercise, weight_kg, reps FROM v_sets WHERE exercise LIKE '%Squat%' AND type != 'WARMUP' ORDER BY date DESC" --limit 50
```

Queries run on a read-only connection; use SELECT or WITH. Dates are `YYYY-MM-DD` text in the user's time zone, so compare with strings: `WHERE date >= '2026-11-01'`.

## What the data means

- **Units**: weights are kg, distance km (sets) or km in `v_health`, durations seconds (sets) or minutes (workouts), sleep hours. The app may display lbs, but everything here is kg. Body fat is %, tape measurements cm.
- **Set types**: `NORMAL`, `WARMUP`, `DROP`, `FAILURE`. Warm-ups don't count towards volume, PRs or working sets.
- **Working sets**: every set that isn't `WARMUP` (drop and failure sets count). `v_workouts.working_sets` uses the same rule.
- **Body parts**: `CHEST, BACK, SHOULDERS, ARMS, LEGS, CORE, FULL_BODY, CARDIO, OLYMPIC, OTHER`.
- **Tracking**: `WEIGHT_REPS` (weight × reps), `REPS` (bodyweight reps), `DURATION` (seconds), `DISTANCE_DURATION` (cardio).
- **e1rm_kg**: estimated one-rep max, Epley (`weight × (1 + reps/30)`), from straight reps only. **straight_reps** excludes rest-pause reps (`reps` includes them).
- **volume_kg**: weight × reps for weighted, non-warm-up sets; null for bodyweight, assisted, timed and cardio sets.
- **prs**: which records the set broke when it was logged (weight, 1RM, volume, reps, duration, distance, least assist).
- **goal / goal_kg**: what the set aimed for (reps or seconds, at that weight).
- **step**: the progression step (an easier or harder version of the exercise) the set was done at; null when the exercise has no progression or the set predates it. Compare progress within one step, since a harder step starts lower.
- **rir**: reps in reserve the user logged, when they did.
- **Sleep** belongs to the day the user woke up. `sleep_start`/`sleep_end` are local `MM-DD HH:MM`.
- **Missing today or last night**: data reaches the cloud only when the phone syncs (after changes, on opening the app, and every few hours). If the newest day is yesterday, say "the latest synced night/day is …", not that it didn't happen.
- **Measurement origin**: `stronger` = typed into the app, `health connect` = from a scale or another app.
- **Health days** come from Health Connect (phone plus a band through Gadgetbridge); a missing value means no data that day, not zero.
- **Workout heart rate** (`hr_avg`, `hr_max`) comes from the band during the workout; null when it wasn't worn.

## Answering

- Quote the actual numbers and dates you got, and say how many days of data a figure is based on when it's few.
- Prefer comparisons the script already makes (vs the previous period, vs 30/90 days ago) over your own arithmetic. If you must compute, use `query` with SQL rather than adding numbers in your head.
- Don't run more commands than the question needs: one or two usually answer it.
- For health advice, base it on the trends shown, flag gaps in the data, and suggest seeing a doctor for anything that looks medically concerning.
