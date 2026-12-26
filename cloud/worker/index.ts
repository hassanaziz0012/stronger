/**
 * Stronger cloud: the phone pushes its database here (POST /api/sync), and the web app and
 * anything else holding a token read it back through the GET /api/* routes. Everything else is
 * the web app's static files.
 *
 * Three secrets: SYNC_TOKEN can sync and read, EDIT_TOKEN can change data through /api/edit (see
 * edit.ts) and read, READ_TOKEN can only read. Sync is two-way: the phone pulls cloud edits from
 * /api/changes before it pushes, and for each row the newest change wins.
 */

import { changes, edit, edits, undo } from './edit';
import { BUMP_REV, CURRENT_REV, OPTIONAL, REQUIRED, TABLES, columnsOf, isEditable, json, upsertSql, type Row } from './shared';

export { TABLES };

interface Env {
  DB: D1Database;
  ASSETS: Fetcher;
  SYNC_TOKEN: string;
  READ_TOKEN: string;
  /** Can read and change data through /api/edit, but can't sync. Optional: without it, only SYNC_TOKEN edits. */
  EDIT_TOKEN?: string;
}

/** Rows per statement at most; statements are also capped by size (below). */
const ROWS_PER_STATEMENT = 400;
/** Each statement binds its rows as one JSON string, which D1 limits to 2 MB; stay well under. */
const MAX_BYTES_PER_STATEMENT = 800_000;
/** Guards against a runaway client; the phone sends far less per request. */
const MAX_ROWS_PER_REQUEST = 10_000;

/** The first problem with a row, or null. A missing key would otherwise upsert NULL over the stored value. */
function rowProblem(table: string, cols: string[], row: Row): string | null {
  if (!row || typeof row !== 'object' || !Number.isInteger(row.id)) return 'bad id';
  const missing = cols.find((c) => !Object.hasOwn(row, c) && !OPTIONAL[table]?.includes(c));
  if (missing) return `missing column ${missing}`;
  const empty = (REQUIRED[table] ?? []).find((c) => row[c] == null);
  return empty ? `${empty} must not be null` : null;
}

function chunks<T>(list: T[], size: number): T[][] {
  const out: T[][] = [];
  for (let i = 0; i < list.length; i += size) out.push(list.slice(i, i + size));
  return out;
}

/** Splits rows into statements of at most [ROWS_PER_STATEMENT] rows and [MAX_BYTES_PER_STATEMENT] bytes of JSON. */
function chunksBySize(list: Row[]): string[] {
  const enc = new TextEncoder();
  const out: string[] = [];
  let part: string[] = [];
  let bytes = 2;
  for (const row of list) {
    const text = JSON.stringify(row);
    const n = enc.encode(text).length + 1;
    if (part.length && (part.length >= ROWS_PER_STATEMENT || bytes + n > MAX_BYTES_PER_STATEMENT)) {
      out.push(`[${part.join(',')}]`);
      part = [];
      bytes = 2;
    }
    part.push(text);
    bytes += n;
  }
  if (part.length) out.push(`[${part.join(',')}]`);
  return out;
}

async function counts(db: D1Database): Promise<Record<string, number>> {
  const names = Object.keys(TABLES);
  const results = await db.batch(names.map((t) => db.prepare(`SELECT COUNT(*) AS n FROM ${t}`)));
  return Object.fromEntries(names.map((t, i) => [t, (results[i].results[0] as { n: number }).n]));
}

/** A deleted row: a bare id (older apps) or the id and when the phone deleted it. */
type DeleteItem = number | { id: number; _t?: number };

interface SyncRequest {
  /** Empty every table first: the phone is re-sending everything. */
  reset?: boolean;
  /**
   * Rows by table. On editable tables a row may carry `_t`, when the phone last changed it (epoch
   * ms); it's stored only if no newer change from /api/edit is waiting for the phone.
   */
  upserts?: Record<string, Row[]>;
  deletes?: Record<string, DeleteItem[]>;
  meta?: Record<string, string>;
  /** Return row counts so the phone can tell whether this copy matches its own. */
  verify?: boolean;
  /** The last rev the phone pulled from /api/changes: later cloud changes may win over its rows, and a reset is refused while any wait. */
  through_rev?: number;
}

/**
 * Keeps a phone row unless a newer cloud change, one the phone hasn't pulled, is stored for that id.
 * Changes from the phone itself always give way, whatever their times: its clock may have been set
 * back, or its database restored from an older backup. A row with no `_t` (an app from before
 * two-way sync) counts as made now. ?2 is now, ?3 the last rev the phone pulled.
 */
const newerThanStored = (table: string) =>
  `NOT EXISTS (SELECT 1 FROM row_versions v WHERE v.tbl = '${table}' AND v.row_id = json_extract(value, '$.id')
     AND v.origin = 'cloud' AND v.rev > ?3 AND v.updated_at > COALESCE(json_extract(value, '$._t'), ?2))`;

/** Records the phone's change in row_versions, for the same rows [newerThanStored] lets through. */
const phoneVersionSql = (table: string, deleted: 0 | 1) =>
  `INSERT INTO row_versions (tbl, row_id, updated_at, deleted, origin, rev)
   SELECT '${table}', json_extract(value, '$.id'), COALESCE(json_extract(value, '$._t'), ?2), ${deleted}, 'phone', ${CURRENT_REV}
   FROM json_each(?1) WHERE ${newerThanStored(table)}
   ON CONFLICT(tbl, row_id) DO UPDATE SET updated_at = excluded.updated_at, deleted = excluded.deleted, origin = 'phone', rev = excluded.rev`;

const staleCountSql = (table: string) => `SELECT COUNT(*) AS n FROM json_each(?1) WHERE NOT (${newerThanStored(table)})`;

async function sync(env: Env, body: SyncRequest): Promise<Response> {
  const db = env.DB;
  const now = Date.now();
  const statements: D1PreparedStatement[] = [db.prepare(BUMP_REV)];
  /** Indexes in [statements] of the counts of phone changes that lost to a newer stored change. */
  const staleAt: number[] = [];
  let rows = 0;
  const through = Number.isInteger(body.through_rev) ? (body.through_rev as number) : 0;

  if (body.reset) {
    // A reset would wipe cloud changes the phone hasn't pulled; make it pull first.
    const waiting = await db
      .prepare(`SELECT COUNT(*) AS n FROM row_versions WHERE origin = 'cloud' AND rev > ?1`)
      .bind(through)
      .first<{ n: number }>();
    if (waiting && waiting.n > 0) return json({ error: 'the cloud has changes this phone has not pulled yet', code: 'unpulled' }, 409);
    // Versions stay: they still say which side changed each row last.
    for (const t of Object.keys(TABLES)) statements.push(db.prepare(`DELETE FROM ${t}`));
  }

  for (const [table, list] of Object.entries(body.deletes ?? {})) {
    if (!columnsOf(table)) return json({ error: `unknown table ${table}` }, 400);
    if (!Array.isArray(list)) return json({ error: `bad ids for ${table}` }, 400);
    const items = list.map((x) => (typeof x === 'number' ? { id: x } : x));
    if (items.some((x) => !x || typeof x !== 'object' || !Number.isInteger(x.id) || (x._t != null && !Number.isFinite(x._t)))) {
      return json({ error: `bad ids for ${table}` }, 400);
    }
    rows += items.length;
    for (const part of chunks(items, ROWS_PER_STATEMENT * 5)) {
      const arg = JSON.stringify(part);
      if (isEditable(table)) {
        staleAt.push(statements.length);
        statements.push(db.prepare(staleCountSql(table)).bind(arg, now, through));
        statements.push(
          db.prepare(`DELETE FROM ${table} WHERE id IN (SELECT json_extract(value, '$.id') FROM json_each(?1) WHERE ${newerThanStored(table)})`).bind(arg, now, through),
        );
        statements.push(db.prepare(phoneVersionSql(table, 1)).bind(arg, now, through));
      } else {
        statements.push(db.prepare(`DELETE FROM ${table} WHERE id IN (SELECT json_extract(value, '$.id') FROM json_each(?1))`).bind(arg));
      }
    }
  }

  for (const [table, list] of Object.entries(body.upserts ?? {})) {
    const cols = columnsOf(table);
    if (!cols) return json({ error: `unknown table ${table}` }, 400);
    if (!Array.isArray(list)) return json({ error: `bad rows for ${table}` }, 400);
    for (const row of list) {
      const problem = rowProblem(table, cols, row) ?? (row._t != null && !Number.isFinite(row._t) ? 'bad _t' : null);
      if (problem) return json({ error: `bad row in ${table}: ${problem}` }, 400);
    }
    rows += list.length;
    if (isEditable(table)) {
      const sql = upsertSql(table, cols, newerThanStored(table));
      for (const part of chunksBySize(list)) {
        staleAt.push(statements.length);
        statements.push(db.prepare(staleCountSql(table)).bind(part, now, through));
        // The row first: the version write below changes what newerThanStored sees.
        statements.push(db.prepare(sql).bind(part, now, through));
        statements.push(db.prepare(phoneVersionSql(table, 0)).bind(part, now, through));
      }
    } else {
      const sql = upsertSql(table, cols);
      for (const part of chunksBySize(list)) statements.push(db.prepare(sql).bind(part));
    }
  }

  if (rows > MAX_ROWS_PER_REQUEST) return json({ error: `too many rows (${rows}); send at most ${MAX_ROWS_PER_REQUEST} per request` }, 413);

  const meta: Record<string, string> = { ...(body.meta ?? {}), last_sync_at: String(now) };
  delete meta.rev;
  statements.push(
    db
      .prepare(`INSERT INTO meta (key, value) SELECT key, value FROM json_each(?1) WHERE true ON CONFLICT(key) DO UPDATE SET value = excluded.value`)
      .bind(JSON.stringify(meta)),
  );
  statements.push(db.prepare(`SELECT ${CURRENT_REV} AS rev`));

  // One batch is one transaction: a request lands whole or not at all.
  const results = await db.batch(statements);
  const skipped = staleAt.reduce((sum, i) => sum + (results[i].results[0] as { n: number }).n, 0);
  const rev = (results[results.length - 1].results[0] as { rev: number }).rev;
  return json({ ok: true, rows, skipped, rev, counts: body.verify ? await counts(db) : undefined });
}

// ---------------- Reads ----------------

const SET_WITH_WORKOUT = `SELECT s.*, w.started_at, w.name AS workout_name FROM sets s JOIN workouts w ON w.id = s.workout_id`;

async function all<T = Record<string, unknown>>(db: D1Database, sql: string, ...args: unknown[]): Promise<T[]> {
  return (await db.prepare(sql).bind(...args).all<T>()).results;
}

async function read(env: Env, path: string, params: URLSearchParams): Promise<Response> {
  const db = env.DB;
  let m: RegExpMatchArray | null;

  if (path === '/api/meta') {
    const rows = await all<{ key: string; value: string }>(db, 'SELECT key, value FROM meta');
    return json({ meta: Object.fromEntries(rows.map((r) => [r.key, r.value])) });
  }

  if (path === '/api/overview') {
    const [totals, starts, weight, records, meta] = await db.batch([
      db.prepare(
        `SELECT (SELECT COUNT(*) FROM workouts) AS workouts,
                (SELECT COALESCE(SUM(MAX(ended_at - started_at - COALESCE(paused_ms, 0), 0)), 0) FROM workouts) AS duration_ms,
                (SELECT MIN(started_at) FROM workouts) AS first_at,
                COUNT(*) AS sets,
                -- Sets in plates have a weight_kg, and count, once a plate's weight is known.
                -- Volume lifted: same rule as countsVolume() in SessionOps.kt and web/src/format.ts.
                COALESCE(SUM(CASE WHEN e.tracking = 'WEIGHT_REPS' AND e.equipment != 'ASSISTED_BODYWEIGHT' AND s.type != 'WARMUP' THEN s.weight_kg * s.reps END), 0) AS volume_kg
         FROM sets s LEFT JOIN exercises e ON e.id = s.exercise_id`,
      ),
      db.prepare('SELECT started_at FROM workouts ORDER BY started_at'),
      db.prepare(`SELECT taken_at, value FROM measurements WHERE kind = 'WEIGHT' ORDER BY taken_at`),
      db.prepare(`${SET_WITH_WORKOUT} WHERE s.pr_mask != 0 ORDER BY w.started_at DESC, s.exercise_index, s.set_index LIMIT 12`),
      db.prepare('SELECT key, value FROM meta'),
    ]);
    return json({
      totals: totals.results[0],
      starts: (starts.results as { started_at: number }[]).map((r) => r.started_at),
      weight: weight.results,
      records: records.results,
      meta: Object.fromEntries((meta.results as { key: string; value: string }[]).map((r) => [r.key, r.value])),
    });
  }

  if (path === '/api/workouts') {
    // Malformed values fall back to the defaults instead of binding NaN.
    const beforeParam = Number(params.get('before'));
    const before = params.get('before') !== null && Number.isFinite(beforeParam) ? beforeParam : Number.MAX_SAFE_INTEGER;
    const limitParam = Number(params.get('limit'));
    const limit = Math.min(Math.max(params.get('limit') !== null && Number.isFinite(limitParam) ? Math.floor(limitParam) : 20, 1), 100);
    // Pages go by (started_at, id) so workouts that start at the same moment aren't skipped.
    const idParam = Number(params.get('before_id'));
    const beforeId = params.get('before_id') !== null && Number.isFinite(idParam) ? idParam : Number.MAX_SAFE_INTEGER;
    const older = `(started_at < ?1 OR (started_at = ?1 AND id < ?3))`;
    const page = `SELECT id FROM workouts WHERE ${older} ORDER BY started_at DESC, id DESC LIMIT ?2`;
    const [workouts, sets] = await db.batch([
      db.prepare(`SELECT * FROM workouts WHERE ${older} ORDER BY started_at DESC, id DESC LIMIT ?2`).bind(before, limit, beforeId),
      db.prepare(`SELECT * FROM sets WHERE workout_id IN (${page}) ORDER BY workout_id, exercise_index, set_index`).bind(before, limit, beforeId),
    ]);
    return json({ workouts: workouts.results, sets: sets.results });
  }

  if ((m = path.match(/^\/api\/workouts\/(-?\d+)$/))) {
    const id = Number(m[1]);
    const [workout, sets] = await db.batch([
      db.prepare('SELECT * FROM workouts WHERE id = ?1').bind(id),
      db.prepare('SELECT * FROM sets WHERE workout_id = ?1 ORDER BY exercise_index, set_index').bind(id),
    ]);
    if (!workout.results.length) return json({ error: 'not found' }, 404);
    return json({ workout: workout.results[0], sets: sets.results });
  }

  if (path === '/api/exercises') {
    const [exercises, usage, machines] = await db.batch([
      db.prepare('SELECT * FROM exercises ORDER BY name COLLATE NOCASE'),
      db.prepare(
        `SELECT s.exercise_id, COUNT(DISTINCT s.workout_id) AS workouts, COUNT(*) AS sets, MAX(w.started_at) AS last_at
         FROM sets s JOIN workouts w ON w.id = s.workout_id GROUP BY s.exercise_id`,
      ),
      db.prepare('SELECT * FROM machines ORDER BY name COLLATE NOCASE'),
    ]);
    return json({ exercises: exercises.results, usage: usage.results, machines: machines.results });
  }

  if ((m = path.match(/^\/api\/exercises\/(-?\d+)$/))) {
    const id = Number(m[1]);
    const [exercise, sets, progressions] = await db.batch([
      db.prepare('SELECT * FROM exercises WHERE id = ?1').bind(id),
      db.prepare(`${SET_WITH_WORKOUT} WHERE s.exercise_id = ?1 ORDER BY w.started_at DESC, w.id DESC, s.exercise_index, s.set_index`).bind(id),
      db.prepare('SELECT * FROM progressions WHERE exercise_id = ?1 ORDER BY position, id').bind(id),
    ]);
    if (!exercise.results.length) return json({ error: 'not found' }, 404);
    return json({ exercise: exercise.results[0], sets: sets.results, progressions: progressions.results });
  }

  if (path === '/api/measurements') {
    return json({ measurements: await all(db, 'SELECT * FROM measurements ORDER BY taken_at DESC') });
  }

  if (path === '/api/health') {
    // ?days=N limits to the last N days (default: everything).
    const daysParam = Number(params.get('days') ?? 0);
    const days = Number.isFinite(daysParam) ? Math.floor(daysParam) : 0;
    let since = 0;
    if (days > 0) {
      // health_days ids are epoch days in the phone's time zone, so find today there (meta.timezone), not in UTC.
      const tz = (await db.prepare("SELECT value FROM meta WHERE key = 'timezone'").first<{ value: string }>())?.value;
      let today = Math.floor(Date.now() / 86_400_000);
      try {
        const parts = new Intl.DateTimeFormat('en-CA', { timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date()).split('-').map(Number);
        today = Math.floor(Date.UTC(parts[0], parts[1] - 1, parts[2]) / 86_400_000);
      } catch { /* missing or unknown zone: UTC */ }
      since = today - days;
    }
    const [d, s] = await db.batch([
      db.prepare('SELECT * FROM health_days WHERE id >= ?1 ORDER BY id').bind(since),
      db.prepare('SELECT * FROM health_sessions WHERE started_at >= ?1 ORDER BY started_at DESC').bind(since * 86_400_000 - 86_400_000),
    ]);
    return json({ days: d.results, sessions: s.results });
  }

  if (path === '/api/export') {
    // Every table in full, for tools that want a local copy (e.g. .claude/skills/stronger-data).
    const names = Object.keys(TABLES);
    const results = await db.batch([...names.map((t) => db.prepare(`SELECT * FROM ${t} ORDER BY id`)), db.prepare('SELECT key, value FROM meta')]);
    const meta = results[names.length].results as { key: string; value: string }[];
    return json({
      exported_at: Date.now(),
      meta: Object.fromEntries(meta.map((r) => [r.key, r.value])),
      // Column names too, so a table with no rows still has a schema for local copies.
      columns: TABLES,
      tables: Object.fromEntries(names.map((t, i) => [t, results[i].results])),
    });
  }

  if (path === '/api/templates') {
    return json({ templates: await all(db, 'SELECT * FROM templates ORDER BY position, created_at DESC') });
  }

  return json({ error: 'not found' }, 404);
}

// ---------------- Plumbing ----------------

async function sameSecret(a: string, b: string | undefined): Promise<boolean> {
  if (!b) return false;
  const enc = new TextEncoder();
  const [ha, hb] = await Promise.all([crypto.subtle.digest('SHA-256', enc.encode(a)), crypto.subtle.digest('SHA-256', enc.encode(b))]);
  return crypto.subtle.timingSafeEqual(ha, hb);
}

/** "write" for the sync token, "edit" for the edit token, "read" for the read token, null otherwise. */
async function scopeOf(request: Request, env: Env): Promise<'write' | 'edit' | 'read' | null> {
  const token = request.headers.get('authorization')?.match(/^Bearer\s+(.+)$/i)?.[1]?.trim();
  if (!token) return null;
  if (await sameSecret(token, env.SYNC_TOKEN)) return 'write';
  if (await sameSecret(token, env.EDIT_TOKEN)) return 'edit';
  if (await sameSecret(token, env.READ_TOKEN)) return 'read';
  return null;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (!url.pathname.startsWith('/api/')) return env.ASSETS.fetch(request);

    const scope = await scopeOf(request, env);
    if (!scope) return json({ error: 'unauthorized' }, 401);

    try {
      if (url.pathname === '/api/ping') return json({ ok: true, scope });
      if (url.pathname === '/api/sync' || url.pathname === '/api/edit' || url.pathname === '/api/undo') {
        if (request.method !== 'POST') return json({ error: 'POST only' }, 405);
        const sync_ = url.pathname === '/api/sync';
        if (scope === 'read' || (sync_ && scope !== 'write')) return json({ error: sync_ ? 'only the sync token can sync' : 'this token is read-only' }, 403);
        let body: unknown;
        try {
          body = await request.json();
        } catch {
          return json({ error: 'body is not valid JSON' }, 400);
        }
        if (!body || typeof body !== 'object' || Array.isArray(body)) return json({ error: 'body must be an object' }, 400);
        if (sync_) return await sync(env, body as SyncRequest);
        if (url.pathname === '/api/edit') return await edit(env.DB, body as Parameters<typeof edit>[1]);
        return await undo(env.DB, body as Parameters<typeof undo>[1]);
      }
      if (request.method !== 'GET') return json({ error: 'GET only' }, 405);
      if (url.pathname === '/api/changes') return await changes(env.DB, url.searchParams);
      if (url.pathname === '/api/edits') return await edits(env.DB, url.searchParams);
      return await read(env, url.pathname, url.searchParams);
    } catch (e) {
      const message = e instanceof Error ? e.message : String(e);
      // D1's daily free-plan limits surface as errors; say so plainly.
      return json({ error: message }, /limit/i.test(message) ? 429 : 500);
    }
  },
} satisfies ExportedHandler<Env>;
