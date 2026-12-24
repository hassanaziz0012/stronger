-- Counting plates: machines whose plates have no weight written on them, the one each exercise is on,
-- and sets measured in plates on one. weight_kg of such a set is plates x plate_kg, NULL while a
-- plate's weight isn't known; the phone works it out.

CREATE TABLE machines (
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  plate_kg REAL,                      -- what one plate weighs; NULL = not known
  is_archived INTEGER NOT NULL DEFAULT 0
);

ALTER TABLE exercises ADD COLUMN current_machine_id INTEGER;  -- the machine it was last done on; NULL = in kg
ALTER TABLE sets ADD COLUMN machine_id INTEGER;               -- the machine the set was done on; NULL = in kg
ALTER TABLE sets ADD COLUMN plates REAL;                      -- plates on it
ALTER TABLE sets ADD COLUMN goal_plates REAL;                 -- goal_kg, in plates
