-- Two-way sync: the phone and Claude (through /api/edit) can both change rows, and for each row
-- the newest change wins. Every stored change of an editable row gets a version here, a deleted
-- row keeps its version as a tombstone (deleted = 1) so an older edit can't bring it back, and
-- `rev` (a counter in meta, bumped once per request) lets the phone pull only what's new.
-- Health tables aren't listed here: they are rebuilt from Health Connect on the phone.

CREATE TABLE row_versions (
  tbl TEXT NOT NULL,                -- exercises, progressions, workouts, sets, templates, measurements
  row_id INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,      -- when the change was made, epoch ms (phone clock for phone changes)
  deleted INTEGER NOT NULL DEFAULT 0,
  origin TEXT NOT NULL,             -- 'phone' or 'cloud'
  rev INTEGER NOT NULL,             -- meta.rev when the change was stored
  PRIMARY KEY (tbl, row_id)
);
CREATE INDEX row_versions_origin_rev ON row_versions (origin, rev);

-- Each /api/edit request, with every row before and after, so it can be shown and undone.
CREATE TABLE edit_log (
  id INTEGER PRIMARY KEY,
  at INTEGER NOT NULL,
  note TEXT NOT NULL DEFAULT '',
  changes TEXT NOT NULL,            -- JSON [{table, id, before, after}]; before null = added, after null = deleted
  undo_of INTEGER,                  -- the edit this one undid
  undone_by INTEGER                 -- the edit that undid this one
);

INSERT INTO meta (key, value) VALUES ('rev', '0') ON CONFLICT(key) DO NOTHING;
