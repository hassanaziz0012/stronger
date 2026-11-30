-- Focus metrics per exercise, pool templates, and the band's extra daily health figures.

ALTER TABLE exercises ADD COLUMN focus_metrics TEXT;       -- comma-separated metric names; NULL = default, '' = none

ALTER TABLE templates ADD COLUMN is_pool INTEGER NOT NULL DEFAULT 0;  -- draws a random few exercises each workout
ALTER TABLE templates ADD COLUMN pool_draw INTEGER;                   -- how many it draws; NULL = 6

ALTER TABLE health_days ADD COLUMN heart_rate_min INTEGER;
ALTER TABLE health_days ADD COLUMN heart_rate_avg INTEGER;
ALTER TABLE health_days ADD COLUMN heart_rate_max INTEGER;
ALTER TABLE health_days ADD COLUMN spo2 REAL;               -- average blood oxygen, %
ALTER TABLE health_days ADD COLUMN hrv_ms REAL;             -- average RMSSD, ms
ALTER TABLE health_days ADD COLUMN active_kcal REAL;
ALTER TABLE health_days ADD COLUMN distance_m REAL;
ALTER TABLE health_days ADD COLUMN sleep_deep_minutes INTEGER;
ALTER TABLE health_days ADD COLUMN sleep_light_minutes INTEGER;
ALTER TABLE health_days ADD COLUMN sleep_rem_minutes INTEGER;
ALTER TABLE health_days ADD COLUMN sleep_awake_minutes INTEGER;
ALTER TABLE health_days ADD COLUMN source TEXT;             -- apps whose figures were used, comma-separated
