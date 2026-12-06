-- When each sleep stage began and ended, for the night's timeline: comma-separated
-- <code><start epoch seconds>+<length seconds>, codes A awake, R REM, L light, D deep.

ALTER TABLE health_days ADD COLUMN sleep_stages TEXT;
