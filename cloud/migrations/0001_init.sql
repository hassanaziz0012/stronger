-- A mirror of the phone's Room database. The phone is the source of truth: it pushes changed
-- rows by id and deletes rows it no longer has, so ids here are the phone's ids.
-- Times are epoch milliseconds; weights kg; distance km; lengths cm.
-- No foreign keys: rows arrive in whatever order the phone sends them.

CREATE TABLE exercises (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  body_part TEXT NOT NULL,          -- CHEST, BACK, SHOULDERS, ARMS, LEGS, CORE, FULL_BODY, CARDIO, OLYMPIC, OTHER
  equipment TEXT NOT NULL,          -- BARBELL, DUMBBELL, ..., ASSISTED_BODYWEIGHT, REPS_ONLY, DURATION, CARDIO, OTHER
  tracking TEXT NOT NULL,           -- WEIGHT_REPS, REPS, DURATION, DISTANCE_DURATION
  notes TEXT NOT NULL DEFAULT '',
  is_custom INTEGER NOT NULL DEFAULT 0,
  is_archived INTEGER NOT NULL DEFAULT 0,
  rest_seconds INTEGER,
  rep_min INTEGER,
  rep_max INTEGER,
  increment_kg REAL
);

CREATE TABLE workouts (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  notes TEXT NOT NULL DEFAULT '',
  started_at INTEGER NOT NULL,
  ended_at INTEGER NOT NULL,
  template_id INTEGER
);
CREATE INDEX workouts_started_at ON workouts (started_at);

CREATE TABLE sets (
  id INTEGER PRIMARY KEY,
  workout_id INTEGER NOT NULL,
  exercise_id INTEGER NOT NULL,
  exercise_index INTEGER NOT NULL,  -- order of the exercise within the workout
  set_index INTEGER NOT NULL,       -- order of the set within the exercise
  type TEXT NOT NULL,               -- NORMAL, WARMUP, DROP, FAILURE
  weight_kg REAL,                   -- for assisted exercises, the assistance
  reps INTEGER,                     -- total reps, rest-pause reps included
  seconds INTEGER,
  distance_km REAL,
  pr_mask INTEGER NOT NULL DEFAULT 0, -- 1 weight, 2 est. 1RM, 4 volume, 8 reps, 16 duration, 32 distance, 64 least assist
  superset_id INTEGER,
  exercise_note TEXT NOT NULL DEFAULT '',
  rest_seconds INTEGER,
  rir INTEGER,                      -- reps in reserve (4 means 4+)
  pause_reps TEXT NOT NULL DEFAULT '[]', -- JSON array of reps done after each rest-pause
  goal INTEGER,                     -- reps (or seconds, for timed exercises) the set aimed for
  goal_kg REAL
);
CREATE INDEX sets_workout_id ON sets (workout_id);
CREATE INDEX sets_exercise_id ON sets (exercise_id);

CREATE TABLE templates (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  notes TEXT NOT NULL DEFAULT '',
  exercises TEXT NOT NULL DEFAULT '[]', -- JSON: [{exerciseId, note, restSeconds, supersetId, sets: [{type, weightKg, reps, seconds, distanceKm}]}]
  created_at INTEGER NOT NULL,
  last_used_at INTEGER,
  position INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE measurements (
  id INTEGER PRIMARY KEY,
  kind TEXT NOT NULL,               -- WEIGHT (kg), BODY_FAT (%), WAIST, CHEST, SHOULDERS, ARMS, THIGHS, CALVES, HIPS, NECK (cm)
  taken_at INTEGER NOT NULL,
  value REAL NOT NULL,
  hc_id TEXT                        -- Health Connect record id when it came from another app
);
CREATE INDEX measurements_kind_taken_at ON measurements (kind, taken_at);

-- Phone settings worth knowing when reading the data: unit, weekly_goal, seed_color, last_sync_at.
CREATE TABLE meta (
  key TEXT PRIMARY KEY,
  value TEXT
);
