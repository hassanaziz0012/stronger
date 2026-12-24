/** What index.ts and edit.ts both need: the tables the phone mirrors and a few helpers. */

/** Columns the phone may write, per table. `id` first. */
export const TABLES: Record<string, string[]> = {
  exercises: ['id', 'name', 'body_part', 'equipment', 'tracking', 'notes', 'is_custom', 'is_archived', 'rest_seconds', 'rep_min', 'rep_max', 'increment_kg', 'focus_metrics', 'current_progression_id', 'current_machine_id'],
  progressions: ['id', 'exercise_id', 'position', 'name', 'notes', 'start_goal', 'advance_goal', 'is_archived'],
  machines: ['id', 'name', 'plate_kg', 'is_archived'],
  workouts: ['id', 'name', 'notes', 'started_at', 'ended_at', 'template_id', 'heart_rate_min', 'heart_rate_avg', 'heart_rate_max', 'paused_ms'],
  sets: [
    'id', 'workout_id', 'exercise_id', 'exercise_index', 'set_index', 'type', 'weight_kg', 'reps', 'seconds', 'distance_km',
    'pr_mask', 'superset_id', 'exercise_note', 'rest_seconds', 'rir', 'pause_reps', 'goal', 'goal_kg', 'progression_id',
    'machine_id', 'plates', 'goal_plates',
  ],
  templates: ['id', 'name', 'notes', 'exercises', 'created_at', 'last_used_at', 'position', 'is_pool', 'pool_draw'],
  measurements: ['id', 'kind', 'taken_at', 'value', 'hc_id'],
  health_days: [
    'id', 'date', 'steps', 'resting_heart_rate', 'sleep_minutes', 'sleep_start', 'sleep_end', 'exercise_minutes',
    'heart_rate_min', 'heart_rate_avg', 'heart_rate_max', 'spo2', 'hrv_ms', 'active_kcal', 'distance_m',
    'sleep_deep_minutes', 'sleep_light_minutes', 'sleep_rem_minutes', 'sleep_awake_minutes', 'sleep_stages', 'source',
  ],
  health_sessions: ['id', 'hc_id', 'title', 'exercise_type', 'type_label', 'started_at', 'ended_at', 'source'],
};

/** Columns that are NOT NULL without a default: a row missing one can never be stored. */
export const REQUIRED: Record<string, string[]> = {
  exercises: ['name', 'body_part', 'equipment', 'tracking'],
  progressions: ['exercise_id', 'position', 'name'],
  machines: ['name'],
  workouts: ['name', 'started_at', 'ended_at'],
  sets: ['workout_id', 'exercise_id', 'exercise_index', 'set_index', 'type'],
  templates: ['name', 'created_at'],
  measurements: ['kind', 'taken_at', 'value'],
  health_days: ['date'],
  health_sessions: ['hc_id', 'title', 'exercise_type', 'type_label', 'started_at', 'ended_at', 'source'],
};

/**
 * Columns a phone row may leave out, meaning NULL: the app only sends them when they hold something,
 * and one from before plates doesn't know them. Any other missing column is a mistake.
 */
export const OPTIONAL: Record<string, string[]> = {
  exercises: ['current_machine_id'],
  sets: ['machine_id', 'plates', 'goal_plates'],
};

export type Row = Record<string, unknown> & { id: number };

export function upsertSql(table: string, cols: string[], where = 'true'): string {
  const values = cols.map((c) => `json_extract(value, '$.${c}')`).join(', ');
  const updates = cols.filter((c) => c !== 'id').map((c) => `${c} = excluded.${c}`).join(', ');
  // A WHERE clause (even "WHERE true") stops SQLite reading ON CONFLICT as part of a join.
  return `INSERT INTO ${table} (${cols.join(', ')}) SELECT ${values} FROM json_each(?1) WHERE ${where} ON CONFLICT(id) DO UPDATE SET ${updates}`;
}

/** Own tables only: a plain-object lookup would also accept "constructor", "toString"... */
export const columnsOf = (table: string): string[] | undefined => (Object.hasOwn(TABLES, table) ? TABLES[table] : undefined);

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
  });
}


/**
 * Tables both the phone and Claude may change, parents first. Each change to one of these gets a
 * version in row_versions (migration 0007), so the newest change wins whichever side made it.
 * Health tables aren't here: the phone rebuilds them from Health Connect.
 */
export const EDITABLE = ['exercises', 'progressions', 'machines', 'workouts', 'sets', 'templates', 'measurements'];

export const isEditable = (table: string): boolean => EDITABLE.includes(table);

/** meta.rev, which every request that stores something bumps once, as a subquery. */
export const CURRENT_REV = `(SELECT CAST(value AS INTEGER) FROM meta WHERE key = 'rev')`;

/** Bumps meta.rev; put it first in a batch so every version the batch writes gets the new value. */
export const BUMP_REV = `INSERT INTO meta (key, value) VALUES ('rev', '1') ON CONFLICT(key) DO UPDATE SET value = CAST(value AS INTEGER) + 1`;
