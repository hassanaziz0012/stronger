-- Health Connect data the phone stores: a summary per local day, and workouts other apps recorded.

CREATE TABLE health_days (
  id INTEGER PRIMARY KEY,           -- the day's epoch day (days since 1970-01-01)
  date TEXT NOT NULL,               -- ISO local date, e.g. 2026-11-28
  steps INTEGER,
  resting_heart_rate INTEGER,       -- average resting bpm that day
  sleep_minutes INTEGER,            -- time asleep (awake stages excluded) in sessions that ended that day
  sleep_start INTEGER,              -- bedtime of the longest of those sessions
  sleep_end INTEGER,                -- and its wake time
  exercise_minutes INTEGER          -- minutes of workouts other apps recorded that day
);
CREATE INDEX health_days_date ON health_days (date);

CREATE TABLE health_sessions (
  id INTEGER PRIMARY KEY,
  hc_id TEXT NOT NULL,              -- Health Connect record id
  title TEXT NOT NULL,
  exercise_type INTEGER NOT NULL,   -- Health Connect ExerciseSessionRecord type
  type_label TEXT NOT NULL,         -- Run, Walk, Ride, Swim, Workout...
  started_at INTEGER NOT NULL,
  ended_at INTEGER NOT NULL,
  source TEXT NOT NULL              -- package of the app that recorded it
);
CREATE INDEX health_sessions_started_at ON health_sessions (started_at);
