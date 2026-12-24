/**
 * Changing data from the cloud (Claude, through .claude/skills/stronger-data), and handing those
 * changes to the phone.
 *
 * - POST /api/edit adds, changes and deletes rows of the editable tables, logs the edit and gives
 *   each row a cloud version newer than anything stored, so it wins over older phone copies.
 * - GET /api/changes?since=REV lists cloud changes after REV; the phone applies them before it
 *   pushes its own.
 * - POST /api/undo puts back the rows an edit changed. GET /api/edits lists recent edits.
 *
 * Rows added here get negative ids: the phone's ids count up from 1, so the two never collide.
 */

import { BUMP_REV, CURRENT_REV, EDITABLE, REQUIRED, TABLES, isEditable, json, upsertSql, type Row } from './shared';

type Kind = 'int' | 'real' | 'text' | 'bool' | 'json' | string[];

const BODY_PARTS = ['CHEST', 'BACK', 'SHOULDERS', 'ARMS', 'LEGS', 'CORE', 'FULL_BODY', 'CARDIO', 'OLYMPIC', 'OTHER'];
/** Equipment and the tracking it implies, as in Model.kt. */
const TRACKING_OF: Record<string, string> = {
  BARBELL: 'WEIGHT_REPS', DUMBBELL: 'WEIGHT_REPS', MACHINE: 'WEIGHT_REPS', CABLE: 'WEIGHT_REPS', KETTLEBELL: 'WEIGHT_REPS',
  BAND: 'WEIGHT_REPS', WEIGHTED_BODYWEIGHT: 'WEIGHT_REPS', ASSISTED_BODYWEIGHT: 'WEIGHT_REPS', OTHER: 'WEIGHT_REPS',
  REPS_ONLY: 'REPS', DURATION: 'DURATION', CARDIO: 'DISTANCE_DURATION',
};
const TRACKING = ['WEIGHT_REPS', 'REPS', 'DURATION', 'DISTANCE_DURATION'];
const SET_TYPES = ['NORMAL', 'WARMUP', 'DROP', 'FAILURE'];
const MEASURE_KINDS = ['WEIGHT', 'BODY_FAT', 'WAIST', 'CHEST', 'SHOULDERS', 'ARMS', 'THIGHS', 'CALVES', 'HIPS', 'NECK'];

/** What each editable column holds. Every column of TABLES is here (a test checks). */
export const KINDS: Record<string, Record<string, Kind>> = {
  exercises: {
    id: 'int', name: 'text', body_part: BODY_PARTS, equipment: Object.keys(TRACKING_OF), tracking: TRACKING, notes: 'text',
    is_custom: 'bool', is_archived: 'bool', rest_seconds: 'int', rep_min: 'int', rep_max: 'int', increment_kg: 'real',
    focus_metrics: 'text', current_progression_id: 'int', current_machine_id: 'int',
  },
  progressions: {
    id: 'int', exercise_id: 'int', position: 'int', name: 'text', notes: 'text', start_goal: 'int', advance_goal: 'int', is_archived: 'bool',
  },
  machines: { id: 'int', name: 'text', plate_kg: 'real', is_archived: 'bool' },
  workouts: {
    id: 'int', name: 'text', notes: 'text', started_at: 'int', ended_at: 'int', template_id: 'int',
    heart_rate_min: 'int', heart_rate_avg: 'int', heart_rate_max: 'int', paused_ms: 'int',
  },
  sets: {
    id: 'int', workout_id: 'int', exercise_id: 'int', exercise_index: 'int', set_index: 'int', type: SET_TYPES, weight_kg: 'real',
    reps: 'int', seconds: 'int', distance_km: 'real', pr_mask: 'int', superset_id: 'int', exercise_note: 'text', rest_seconds: 'int',
    rir: 'int', pause_reps: 'json', goal: 'int', goal_kg: 'real', progression_id: 'int',
    machine_id: 'int', plates: 'real', goal_plates: 'real',
  },
  templates: {
    id: 'int', name: 'text', notes: 'text', exercises: 'json', created_at: 'int', last_used_at: 'int', position: 'int',
    is_pool: 'bool', pool_draw: 'int',
  },
  measurements: { id: 'int', kind: MEASURE_KINDS, taken_at: 'int', value: 'real', hc_id: 'text' },
};

/** Values a new row gets for columns the edit leaves out (besides NULL). */
const DEFAULTS: Record<string, (now: number) => Record<string, unknown>> = {
  exercises: () => ({ notes: '', is_custom: 1, is_archived: 0 }),
  progressions: () => ({ notes: '', is_archived: 0 }),
  machines: () => ({ is_archived: 0 }),
  workouts: () => ({ notes: '', paused_ms: 0 }),
  // pr_mask: the phone works records out again when it applies the change.
  sets: () => ({ type: 'NORMAL', pr_mask: 0, exercise_note: '', pause_reps: '[]' }),
  templates: (now) => ({ notes: '', exercises: '[]', created_at: now, position: 0, is_pool: 0 }),
  measurements: () => ({}),
};

/** Columns that point at another table's rows. Values may be "@name" for a row added in the same edit. */
const REFS: Record<string, Record<string, string>> = {
  exercises: { current_progression_id: 'progressions', current_machine_id: 'machines' },
  progressions: { exercise_id: 'exercises' },
  machines: {},
  workouts: { template_id: 'templates' },
  sets: { workout_id: 'workouts', exercise_id: 'exercises', progression_id: 'progressions', machine_id: 'machines' },
  templates: {},
  measurements: {},
};

/** One row's change. `t` is the version it got; undo checks the row still has it. */
export interface Change {
  table: string;
  id: number;
  before: Row | null;
  after: Row | null;
  t?: number;
}

interface EditRequest {
  note?: string;
  dry_run?: boolean;
  /** Rows to add (no id; `_ref` names it for "@name" references) or change (id plus the fields to change). */
  upserts?: Record<string, Record<string, unknown>[]>;
  deletes?: Record<string, number[]>;
}

class Refused extends Error {}

const refuse = (message: string): never => {
  throw new Refused(message);
};

async function rowsById(db: D1Database, tables: Record<string, Set<number>>): Promise<Record<string, Map<number, Row>>> {
  const names = Object.keys(tables).filter((t) => tables[t].size);
  const out: Record<string, Map<number, Row>> = Object.fromEntries(EDITABLE.map((t) => [t, new Map()]));
  if (!names.length) return out;
  const results = await db.batch(
    names.map((t) => db.prepare(`SELECT * FROM ${t} WHERE id IN (SELECT value FROM json_each(?1))`).bind(JSON.stringify([...tables[t]]))),
  );
  names.forEach((t, i) => {
    for (const row of results[i].results as Row[]) out[t].set(row.id, tidy(t, row));
  });
  return out;
}

/** Keeps a row to TABLES' columns, so nothing else reaches the mirror or the log. */
const tidy = (table: string, row: Record<string, unknown>): Row =>
  Object.fromEntries(TABLES[table].map((c) => [c, row[c] ?? null])) as Row;

function checkValue(table: string, col: string, value: unknown): unknown {
  const kind = KINDS[table][col];
  if (kind === undefined) refuse(`${table} has no column ${col}`);
  if (value === null) return null;
  const where = `${table}.${col}`;
  if (Array.isArray(kind)) {
    if (typeof value !== 'string' || !kind.includes(value)) refuse(`${where} must be one of ${kind.join(', ')}`);
    return value;
  }
  switch (kind) {
    case 'int':
      if (!Number.isInteger(value)) refuse(`${where} must be a whole number`);
      return value;
    case 'real':
      if (typeof value !== 'number' || !Number.isFinite(value)) refuse(`${where} must be a number`);
      return value;
    case 'bool':
      if (value === true || value === 1) return 1;
      if (value === false || value === 0) return 0;
      return refuse(`${where} must be true or false`);
    case 'text':
      if (typeof value !== 'string') refuse(`${where} must be text`);
      return value;
    case 'json': {
      let parsed = value;
      if (typeof value === 'string') {
        try {
          parsed = JSON.parse(value);
        } catch {
          refuse(`${where} must be a JSON array`);
        }
      }
      if (!Array.isArray(parsed)) refuse(`${where} must be a JSON array`);
      if (col === 'pause_reps' && (parsed as unknown[]).some((n) => !Number.isInteger(n))) refuse(`${where} must hold whole numbers`);
      return JSON.stringify(parsed);
    }
  }
  return value;
}

/** Works out every row an edit changes, without storing anything. Throws [Refused] for a bad request. */
async function plan(db: D1Database, body: EditRequest, now: number): Promise<Change[]> {
  const upserts = body.upserts ?? {};
  const deletes = body.deletes ?? {};
  if (typeof upserts !== 'object' || Array.isArray(upserts) || typeof deletes !== 'object' || Array.isArray(deletes)) refuse('upserts and deletes must be objects');
  for (const t of [...Object.keys(upserts), ...Object.keys(deletes)]) {
    if (!isEditable(t)) refuse(Object.hasOwn(TABLES, t) ? `${t} comes from Health Connect and can't be edited` : `unknown table ${t}`);
  }

  // Everything to read: the rows named, and the rows their references point at.
  const want: Record<string, Set<number>> = Object.fromEntries(EDITABLE.map((t) => [t, new Set<number>()]));
  for (const [t, list] of Object.entries(upserts)) {
    if (!Array.isArray(list)) refuse(`upserts.${t} must be a list`);
    for (const row of list) {
      if (!row || typeof row !== 'object' || Array.isArray(row)) refuse(`each row in upserts.${t} must be an object`);
      if (row.id != null) {
        if (!Number.isInteger(row.id)) refuse(`bad id in upserts.${t}`);
        want[t].add(row.id as number);
      }
      for (const [col, target] of Object.entries(REFS[t])) if (Number.isInteger(row[col])) want[target].add(row[col] as number);
    }
  }
  for (const [t, ids] of Object.entries(deletes)) {
    if (!Array.isArray(ids) || ids.some((id) => !Number.isInteger(id))) refuse(`deletes.${t} must be a list of ids`);
    for (const id of ids) want[t].add(id);
  }

  const delWorkouts = deletes.workouts ?? [];
  const delExercises = deletes.exercises ?? [];
  const delProgressions = deletes.progressions ?? [];
  const delMachines = deletes.machines ?? [];
  const stored = await rowsById(db, want);
  const extra = await db.batch([
      // A deleted workout takes its sets with it.
      db.prepare(`SELECT * FROM sets WHERE workout_id IN (SELECT value FROM json_each(?1))`).bind(JSON.stringify(delWorkouts)),
      // Who still uses an exercise or a progression step that would be deleted.
      db.prepare(
        `SELECT DISTINCT exercise_id AS id FROM sets WHERE exercise_id IN (SELECT value FROM json_each(?1))
         UNION SELECT DISTINCT exercise_id FROM progressions WHERE exercise_id IN (SELECT value FROM json_each(?1)) AND id NOT IN (SELECT value FROM json_each(?2))
         UNION SELECT DISTINCT json_extract(j.value, '$.exerciseId') FROM templates, json_each(templates.exercises) j
               WHERE json_extract(j.value, '$.exerciseId') IN (SELECT value FROM json_each(?1))`,
      ).bind(JSON.stringify(delExercises), JSON.stringify(delProgressions)),
      db.prepare(
        `SELECT DISTINCT progression_id AS id FROM sets WHERE progression_id IN (SELECT value FROM json_each(?1))
         UNION SELECT current_progression_id FROM exercises WHERE current_progression_id IN (SELECT value FROM json_each(?1))`,
      ).bind(JSON.stringify(delProgressions)),
      db.prepare(
        `SELECT DISTINCT machine_id AS id FROM sets WHERE machine_id IN (SELECT value FROM json_each(?1))
         UNION SELECT current_machine_id FROM exercises WHERE current_machine_id IN (SELECT value FROM json_each(?1))`,
      ).bind(JSON.stringify(delMachines)),
      // The lowest id in use or remembered, per table, so new rows go below it.
      ...EDITABLE.map((t) =>
        db.prepare(`SELECT MIN(MIN(COALESCE((SELECT MIN(id) FROM ${t}), 0), COALESCE((SELECT MIN(row_id) FROM row_versions WHERE tbl = '${t}'), 0)), 0) AS low`),
      ),
  ]);
  const setsOfDeleted = (extra[0].results as Row[]).map((r) => tidy('sets', r));
  const usedExercises = (extra[1].results as { id: number }[]).map((r) => r.id);
  const usedProgressions = (extra[2].results as { id: number }[]).map((r) => r.id);
  const usedMachines = (extra[3].results as { id: number }[]).map((r) => r.id);
  const nextId: Record<string, number> = Object.fromEntries(EDITABLE.map((t, i) => [t, (extra[4 + i].results[0] as { low: number }).low - 1]));

  const changes: Change[] = [];
  const touched = new Set<string>();
  const key = (t: string, id: number) => `${t}:${id}`;
  const refs = new Map<string, number>();
  /** Rows to store, with the columns the edit itself set. */
  const pending: { table: string; row: Record<string, unknown>; change: Change; given: Set<string> }[] = [];

  // Adds and changes. References are resolved once every new row has its id.
  for (const t of EDITABLE) {
    for (const input of upserts[t] ?? []) {
      const { _ref, ...fields } = input as Record<string, unknown> & { _ref?: unknown };
      let row: Record<string, unknown>;
      let change: Change;
      if (fields.id != null) {
        const before = stored[t].get(fields.id as number);
        if (!before) refuse(`${t} has no row ${fields.id}; leave id out to add one`);
        if (touched.has(key(t, before!.id))) refuse(`${t} ${before!.id} appears twice`);
        if (t === 'measurements' && before!.hc_id) refuse(`measurement ${before!.id} came from another app through Health Connect; change it there`);
        row = { ...before };
        change = { table: t, id: before!.id, before: before!, after: null };
      } else {
        const id = nextId[t]--;
        row = { ...DEFAULTS[t](now), id };
        change = { table: t, id, before: null, after: null };
        if (_ref != null) {
          if (typeof _ref !== 'string' || !_ref) refuse(`_ref must be a name`);
          if (refs.has(`@${_ref}`)) refuse(`_ref ${_ref} is used twice`);
          refs.set(`@${_ref}`, id);
        }
      }
      for (const [col, value] of Object.entries(fields)) {
        if (col === 'id') continue;
        if (t === 'measurements' && col === 'hc_id') refuse(`measurements.hc_id is set by Health Connect only`);
        row[col] = typeof value === 'string' && value.startsWith('@') && REFS[t][col] ? value : checkValue(t, col, value);
      }
      // The phone works tracking out from equipment, so it can't be set on its own.
      if (t === 'exercises' && row.equipment != null) {
        const tracking = TRACKING_OF[row.equipment as string];
        if (fields.tracking != null && fields.tracking !== tracking) refuse(`tracking follows equipment: ${row.equipment} is ${tracking}`);
        row.tracking = tracking;
      }
      touched.add(key(t, change.id));
      changes.push(change);
      pending.push({ table: t, row, change, given: new Set(Object.keys(fields)) });
    }
  }

  // Deletes: children first, so a workout's sets go before it.
  const deleting = new Set<string>();
  for (const t of [...EDITABLE].reverse()) {
    for (const id of deletes[t] ?? []) {
      const before = stored[t].get(id);
      if (!before) refuse(`${t} has no row ${id}`);
      if (touched.has(key(t, id))) refuse(`${t} ${id} is both changed and deleted`);
      if (t === 'measurements' && before!.hc_id) refuse(`measurement ${id} came from another app through Health Connect; delete it there`);
      if (t === 'exercises' && usedExercises.includes(id)) refuse(`exercise ${id} is used by workouts, progression steps or templates; archive it instead (is_archived: true)`);
      if (t === 'progressions' && usedProgressions.includes(id)) refuse(`progression step ${id} is in use; archive it instead (is_archived: true)`);
      if (t === 'machines' && usedMachines.includes(id)) refuse(`machine ${id} is in use; archive it instead (is_archived: true)`);
      if (t === 'workouts') {
        for (const set of setsOfDeleted.filter((s) => s.workout_id === id)) {
          if (touched.has(key('sets', set.id))) refuse(`set ${set.id} is changed but its workout is deleted`);
          if (!deleting.has(key('sets', set.id))) {
            deleting.add(key('sets', set.id));
            changes.push({ table: 'sets', id: set.id, before: set, after: null });
          }
        }
      }
      if (deleting.has(key(t, id))) continue;
      deleting.add(key(t, id));
      touched.add(key(t, id));
      changes.push({ table: t, id, before: before!, after: null });
    }
  }

  // References: resolve names, then check every target exists after this edit.
  const exists = (t: string, id: number) =>
    !deleting.has(key(t, id)) && (stored[t].has(id) || pending.some((p) => p.table === t && p.change.id === id && !p.change.before));
  for (const { table, row, change, given } of pending) {
    for (const [col, target] of Object.entries(REFS[table])) {
      const value = row[col];
      if (typeof value === 'string') {
        const id = refs.get(value);
        if (id == null) refuse(`${table}.${col} names ${value}, but no new row has _ref ${value.slice(1)}`);
        row[col] = id;
      }
      // A workout may name a template that was deleted since; the phone allows that too.
      if (given.has(col) && row[col] != null && target !== 'templates' && !exists(target, row[col] as number)) {
        refuse(`${table}.${col}: ${target} ${row[col]} doesn't exist`);
      }
    }
    for (const col of REQUIRED[table] ?? []) if (row[col] == null) refuse(`${table} ${change.before ? change.id : '(new)'} needs ${col}`);
    if (table === 'workouts' && (row.ended_at as number) < (row.started_at as number)) refuse(`workout ends before it starts`);
    if (table === 'sets' && row.machine_id == null && (row.plates != null || row.goal_plates != null)) refuse(`plates are counted on a machine: set machine_id too, or use weight_kg`);
    if (table === 'exercises' && row.current_progression_id != null) {
      const step = stored.progressions.get(row.current_progression_id as number) ?? pending.find((p) => p.change.id === row.current_progression_id && p.table === 'progressions')?.row;
      const owner = typeof step?.exercise_id === 'string' ? refs.get(step.exercise_id) : step?.exercise_id;
      if (step && owner !== change.id) refuse(`progression step ${row.current_progression_id} belongs to another exercise`);
    }
    change.after = tidy(table, row);
  }
  // An unchanged row isn't a change.
  return changes.filter((c) => JSON.stringify(c.before) !== JSON.stringify(c.after));
}

/** Stores [changes] as one cloud edit: rows, versions newer than any stored, and the log entry. */
async function store(db: D1Database, changes: Change[], note: string, now: number, undoOf: number | null) {
  // Each row's version: now, or just past what's stored if that's later (a phone clock running fast).
  const tables = [...new Set(changes.map((c) => c.table))];
  const versions = await db.batch(
    tables.map((t) =>
      db
        .prepare(`SELECT row_id, updated_at FROM row_versions WHERE tbl = ?1 AND row_id IN (SELECT value FROM json_each(?2))`)
        .bind(t, JSON.stringify(changes.filter((c) => c.table === t).map((c) => c.id))),
    ),
  );
  const storedT = new Map<string, number>();
  tables.forEach((t, i) => {
    for (const r of versions[i].results as { row_id: number; updated_at: number }[]) storedT.set(`${t}:${r.row_id}`, r.updated_at);
  });
  for (const c of changes) c.t = Math.max(now, (storedT.get(`${c.table}:${c.id}`) ?? 0) + 1);

  const statements: D1PreparedStatement[] = [db.prepare(BUMP_REV)];
  const versionSql = `INSERT INTO row_versions (tbl, row_id, updated_at, deleted, origin, rev)
    SELECT ?1, json_extract(value, '$.id'), json_extract(value, '$.t'), ?3, 'cloud', ${CURRENT_REV} FROM json_each(?2) WHERE true
    ON CONFLICT(tbl, row_id) DO UPDATE SET updated_at = excluded.updated_at, deleted = excluded.deleted, origin = 'cloud', rev = excluded.rev`;
  for (const t of EDITABLE) {
    const kept = changes.filter((c) => c.table === t && c.after);
    if (!kept.length) continue;
    statements.push(db.prepare(upsertSql(t, TABLES[t])).bind(JSON.stringify(kept.map((c) => c.after))));
    statements.push(db.prepare(versionSql).bind(t, JSON.stringify(kept.map((c) => ({ id: c.id, t: c.t }))), 0));
  }
  for (const t of [...EDITABLE].reverse()) {
    const gone = changes.filter((c) => c.table === t && !c.after);
    if (!gone.length) continue;
    statements.push(db.prepare(`DELETE FROM ${t} WHERE id IN (SELECT value FROM json_each(?1))`).bind(JSON.stringify(gone.map((c) => c.id))));
    statements.push(db.prepare(versionSql).bind(t, JSON.stringify(gone.map((c) => ({ id: c.id, t: c.t }))), 1));
  }
  statements.push(
    db.prepare(`INSERT INTO edit_log (at, note, changes, undo_of) VALUES (?1, ?2, ?3, ?4) RETURNING id, ${CURRENT_REV} AS rev`).bind(now, note, JSON.stringify(changes), undoOf),
  );
  const results = await db.batch(statements);
  const { id, rev } = results[results.length - 1].results[0] as { id: number; rev: number };
  if (undoOf != null) await db.prepare(`UPDATE edit_log SET undone_by = ?1 WHERE id = ?2`).bind(id, undoOf).run();
  return { edit_id: id, rev };
}

/** A short line per change, for people and for Claude to read back. */
const summary = (changes: Change[]) =>
  changes.map((c) => ({ table: c.table, id: c.id, action: c.before ? (c.after ? 'change' : 'delete') : 'add', before: c.before, after: c.after }));

export async function edit(db: D1Database, body: EditRequest): Promise<Response> {
  const now = Date.now();
  const note = typeof body.note === 'string' ? body.note.slice(0, 500) : '';
  try {
    const changes = await plan(db, body, now);
    if (body.dry_run) return json({ dry_run: true, changes: summary(changes) });
    if (!changes.length) return json({ edit_id: null, changes: [] });
    const { edit_id, rev } = await store(db, changes, note, now, null);
    return json({ edit_id, rev, changes: summary(changes) });
  } catch (e) {
    if (e instanceof Refused) return json({ error: e.message }, 400);
    throw e;
  }
}

/** Puts back what edit [id] changed. Refuses if a row changed again since, unless [force]. */
export async function undo(db: D1Database, body: { edit_id?: number; force?: boolean; dry_run?: boolean }): Promise<Response> {
  if (!Number.isInteger(body.edit_id)) return json({ error: 'edit_id must be a number' }, 400);
  const entry = await db.prepare(`SELECT * FROM edit_log WHERE id = ?1`).bind(body.edit_id).first<{ changes: string; undone_by: number | null }>();
  if (!entry) return json({ error: `no edit ${body.edit_id}` }, 404);
  if (entry.undone_by != null) return json({ error: `edit ${body.edit_id} was already undone by edit ${entry.undone_by}` }, 409);
  const original = JSON.parse(entry.changes) as Change[];

  const tables = [...new Set(original.map((c) => c.table))];
  const versions = await db.batch(
    tables.map((t) =>
      db.prepare(`SELECT row_id, updated_at FROM row_versions WHERE tbl = ?1 AND row_id IN (SELECT value FROM json_each(?2))`)
        .bind(t, JSON.stringify(original.filter((c) => c.table === t).map((c) => c.id))),
    ),
  );
  const current = new Map<string, number>();
  tables.forEach((t, i) => {
    for (const r of versions[i].results as { row_id: number; updated_at: number }[]) current.set(`${t}:${r.row_id}`, r.updated_at);
  });
  const changedSince = original.filter((c) => current.get(`${c.table}:${c.id}`) !== c.t).map((c) => `${c.table} ${c.id}`);
  if (changedSince.length && !body.force) {
    return json({ error: `changed again since edit ${body.edit_id}: ${changedSince.join(', ')}; pass force to undo anyway`, changed: changedSince }, 409);
  }

  const rows = await rowsById(db, Object.fromEntries(EDITABLE.map((t) => [t, new Set(original.filter((c) => c.table === t).map((c) => c.id))])));
  const changes: Change[] = original
    .map((c) => ({ table: c.table, id: c.id, before: rows[c.table].get(c.id) ?? null, after: c.before }))
    .filter((c) => JSON.stringify(c.before) !== JSON.stringify(c.after));
  if (body.dry_run) return json({ dry_run: true, changes: summary(changes) });
  const now = Date.now();
  const { edit_id, rev } = await store(db, changes, `undo edit ${body.edit_id}`, now, body.edit_id as number);
  return json({ edit_id, rev, changes: summary(changes) });
}

/** Recent edits, newest first; ?id=N gives one edit with every row before and after. */
export async function edits(db: D1Database, params: URLSearchParams): Promise<Response> {
  const id = Number(params.get('id'));
  if (params.get('id') !== null && Number.isInteger(id)) {
    const entry = await db.prepare(`SELECT * FROM edit_log WHERE id = ?1`).bind(id).first<Record<string, unknown> & { changes: string }>();
    if (!entry) return json({ error: `no edit ${id}` }, 404);
    return json({ edit: { ...entry, changes: summary(JSON.parse(entry.changes)) } });
  }
  const limit = Math.min(Math.max(Math.floor(Number(params.get('limit')) || 20), 1), 100);
  const list = await db
    .prepare(`SELECT id, at, note, json_array_length(changes) AS rows, undo_of, undone_by FROM edit_log ORDER BY id DESC LIMIT ?1`)
    .bind(limit)
    .all();
  return json({ edits: list.results });
}

/** Cloud changes after rev [since], for the phone: {rev, changes: {table: [{id, t, deleted, row}]}}. */
export async function changes(db: D1Database, params: URLSearchParams): Promise<Response> {
  const sinceParam = Number(params.get('since') ?? 0);
  const since = Number.isInteger(sinceParam) && sinceParam > 0 ? sinceParam : 0;
  // One batch, so the rows and the rev are from the same moment.
  const results = await db.batch([
    db.prepare(`SELECT ${CURRENT_REV} AS rev`),
    ...EDITABLE.map((t) =>
      db.prepare(
        `SELECT v.row_id AS _id, v.updated_at AS _t, v.deleted AS _deleted, r.*
         FROM row_versions v LEFT JOIN ${t} r ON r.id = v.row_id
         WHERE v.tbl = ?1 AND v.origin = 'cloud' AND v.rev > ?2 ORDER BY v.row_id`,
      ).bind(t, since),
    ),
  ]);
  const rev = (results[0].results[0] as { rev: number | null }).rev ?? 0;
  const out: Record<string, { id: number; t: number; deleted: boolean; row: Row | null }[]> = {};
  EDITABLE.forEach((t, i) => {
    const list = results[i + 1].results as (Record<string, unknown> & { _id: number; _t: number; _deleted: number })[];
    if (!list.length) return;
    out[t] = list.map(({ _id, _t, _deleted, ...row }) => ({
      id: _id,
      t: _t,
      deleted: _deleted === 1 || row.id == null,
      row: _deleted === 1 || row.id == null ? null : tidy(t, row),
    }));
  });
  return json({ rev, changes: out });
}
