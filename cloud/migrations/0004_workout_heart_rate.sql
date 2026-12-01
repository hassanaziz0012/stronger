-- Heart rate during each workout (bpm), from Health Connect, preferring a band's or watch's.

ALTER TABLE workouts ADD COLUMN heart_rate_min INTEGER;
ALTER TABLE workouts ADD COLUMN heart_rate_avg INTEGER;
ALTER TABLE workouts ADD COLUMN heart_rate_max INTEGER;
