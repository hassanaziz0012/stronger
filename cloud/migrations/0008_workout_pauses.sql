-- Time paused during a workout (ms); NULL = none. It doesn't count: duration = ended_at - started_at - paused_ms.
-- Nullable so that undoing an edit logged before this column existed still works.

ALTER TABLE workouts ADD COLUMN paused_ms INTEGER;
