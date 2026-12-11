-- Progressions: an ordered list of easier-to-harder steps per exercise, the step you're on,
-- and the step each logged set was done at.

CREATE TABLE progressions (
  id INTEGER PRIMARY KEY,
  exercise_id INTEGER NOT NULL,
  position INTEGER NOT NULL,          -- 0 = easiest
  name TEXT NOT NULL,
  notes TEXT NOT NULL DEFAULT '',
  start_goal INTEGER,                 -- reps, or seconds for timed exercises, to start the step at
  advance_goal INTEGER,               -- reps or seconds on every working set before moving up
  is_archived INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX progressions_exercise ON progressions (exercise_id);

ALTER TABLE exercises ADD COLUMN current_progression_id INTEGER;  -- the step you're on; NULL = none
ALTER TABLE sets ADD COLUMN progression_id INTEGER;               -- the step the set was done at; NULL = none
