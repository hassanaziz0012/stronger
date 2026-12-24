import { beforeEach, describe, expect, it } from 'vitest';
import worker from '../worker/index';
import { testDb } from './d1';

// Workers' crypto has timingSafeEqual; Node's doesn't.
Object.defineProperty(crypto.subtle, 'timingSafeEqual', {
  value: (a: ArrayBuffer, b: ArrayBuffer) => Buffer.from(a).equals(Buffer.from(b)),
  configurable: true,
});

const exercise = (id: number, extra = {}) => ({
  id, name: `Ex ${id}`, body_part: 'CHEST', equipment: 'BARBELL', tracking: 'WEIGHT_REPS', notes: '', is_custom: 0, is_archived: 0,
  rest_seconds: null, rep_min: null, rep_max: null, increment_kg: null, focus_metrics: null,
  current_progression_id: null, ...extra,
});
const workout = (id: number, startedAt: number, extra = {}) => ({
  id, name: `W ${id}`, notes: '', started_at: startedAt, ended_at: startedAt + 1000, template_id: null,
  heart_rate_min: null, heart_rate_avg: null, heart_rate_max: null, paused_ms: 0, ...extra,
});

let sqlite: ReturnType<typeof testDb>['sqlite'];
let env: { DB: D1Database; ASSETS: Fetcher; SYNC_TOKEN: string; READ_TOKEN: string };

beforeEach(() => {
  const t = testDb();
  sqlite = t.sqlite;
  env = { DB: t.db, ASSETS: {} as Fetcher, SYNC_TOKEN: 'write', READ_TOKEN: 'read' };
});

const call = (path: string, token = 'write', init: RequestInit = {}) =>
  worker.fetch(new Request(`https://x.test${path}`, { ...init, headers: { authorization: `Bearer ${token}` } }), env);
const post = (body: unknown, token = 'write') => call('/api/sync', token, { method: 'POST', body: typeof body === 'string' ? body : JSON.stringify(body) });
const count = (table: string) => (sqlite.prepare(`SELECT COUNT(*) AS n FROM ${table}`).get() as { n: number }).n;

describe('sync', () => {
  it('upserts rows by id and updates them in place', async () => {
    expect((await post({ upserts: { exercises: [exercise(1)] } })).status).toBe(200);
    expect((await post({ upserts: { exercises: [exercise(1, { name: 'Renamed' })] } })).status).toBe(200);
    expect(sqlite.prepare('SELECT name FROM exercises').all()).toEqual([{ name: 'Renamed' }]);
  });

  it('deletes rows and resets tables', async () => {
    await post({ upserts: { exercises: [exercise(1), exercise(2)] } });
    await post({ deletes: { exercises: [1] } });
    expect(count('exercises')).toBe(1);
    await post({ reset: true });
    expect(count('exercises')).toBe(0);
  });

  it('stores progression steps and the step you are on', async () => {
    const step = { id: 7, exercise_id: 1, position: 0, name: 'Two hands', notes: '', start_goal: 1, advance_goal: 10, is_archived: 0 };
    expect((await post({ upserts: { exercises: [exercise(1, { current_progression_id: 7 })], progressions: [step] } })).status).toBe(200);
    expect(sqlite.prepare('SELECT name, advance_goal FROM progressions').all()).toEqual([{ name: 'Two hands', advance_goal: 10 }]);
    expect(sqlite.prepare('SELECT current_progression_id FROM exercises').all()).toEqual([{ current_progression_id: 7 }]);
    expect((await post({ upserts: { progressions: [{ ...step, name: null }] } })).status).toBe(400);
  });

  it('returns row counts when asked to verify', async () => {
    await post({ upserts: { workouts: [workout(1, 5)] } });
    const body = (await (await post({ verify: true })).json()) as { counts: Record<string, number> };
    expect(body.counts.workouts).toBe(1);
  });

  it('leaves time paused out of the total time trained', async () => {
    await post({ upserts: { workouts: [workout(1, 0, { ended_at: 100, paused_ms: 40 }), workout(2, 200, { ended_at: 250, paused_ms: null })] } });
    const body = (await (await call('/api/overview')).json()) as { totals: { duration_ms: number } };
    expect(body.totals.duration_ms).toBe(110);
  });

  it('rejects inherited property names as tables', async () => {
    for (const table of ['constructor', 'toString', '__proto__']) {
      expect((await post({ upserts: { [table]: [{ id: 1 }] } })).status).toBe(400);
      expect((await post({ deletes: { [table]: [1] } })).status).toBe(400);
    }
  });

  it('rejects rows missing a column instead of blanking the stored value', async () => {
    await post({ upserts: { exercises: [exercise(1)] } });
    const { notes: _notes, ...incomplete } = exercise(1, { name: 'Changed' });
    const res = await post({ upserts: { exercises: [incomplete] } });
    expect(res.status).toBe(400);
    expect(((await res.json()) as { error: string }).error).toContain('notes');
    expect(sqlite.prepare('SELECT name FROM exercises').all()).toEqual([{ name: 'Ex 1' }]);
  });

  it('rejects null in a required column and non-integer ids', async () => {
    expect((await post({ upserts: { exercises: [exercise(1, { name: null })] } })).status).toBe(400);
    expect((await post({ upserts: { exercises: [exercise(1.5)] } })).status).toBe(400);
  });

  it('answers 400 for a body that is not JSON', async () => {
    expect((await post('{nope')).status).toBe(400);
  });

  it('stores nothing when a request fails part-way', async () => {
    const bad = { ...workout(2, 6), name: undefined };
    await post({ upserts: { workouts: [workout(1, 5), bad] } });
    expect(count('workouts')).toBe(0);
  });

  it('splits big payloads into several statements and keeps every row', async () => {
    const rows = Array.from({ length: 1000 }, (_, i) => exercise(i + 1, { notes: 'x'.repeat(2000) }));
    expect((await post({ upserts: { exercises: rows } })).status).toBe(200);
    expect(count('exercises')).toBe(1000);
  });

  it('only lets the write token sync', async () => {
    expect((await post({}, 'read')).status).toBe(403);
    expect((await post({}, 'nope')).status).toBe(401);
  });
});

describe('reads', () => {
  it('pages workouts by (started_at, id) without skipping ties', async () => {
    await post({ upserts: { workouts: [workout(1, 10), workout(2, 10), workout(3, 10), workout(4, 5)] } });
    const ids: number[] = [];
    let cursor = '';
    for (let i = 0; i < 5; i++) {
      const page = (await (await call(`/api/workouts?limit=2${cursor}`, 'read')).json()) as { workouts: { id: number; started_at: number }[] };
      if (!page.workouts.length) break;
      ids.push(...page.workouts.map((w) => w.id));
      const last = page.workouts[page.workouts.length - 1];
      cursor = `&before=${last.started_at}&before_id=${last.id}`;
    }
    expect(ids).toEqual([3, 2, 1, 4]);
  });

  it('exports every table', async () => {
    await post({ upserts: { exercises: [exercise(1)] } });
    const body = (await (await call('/api/export', 'read')).json()) as { tables: Record<string, unknown[]> };
    expect(Object.keys(body.tables).sort()).toEqual(['exercises', 'health_days', 'health_sessions', 'machines', 'measurements', 'progressions', 'sets', 'templates', 'workouts']);
    expect(body.tables.exercises).toHaveLength(1);
  });
});

describe('reads', () => {
  const set = (id: number, workoutId: number, exerciseIndex: number, setIndex: number) => ({
    id, workout_id: workoutId, exercise_id: -1, exercise_index: exerciseIndex, set_index: setIndex, type: 'NORMAL', weight_kg: 50, reps: 5, seconds: null,
    distance_km: null, pr_mask: 0, superset_id: null, exercise_note: '', rest_seconds: null, rir: null, pause_reps: '[]', goal: null,
    goal_kg: null, progression_id: null,
  });

  it('opens workouts and exercises added from the cloud, under negative ids', async () => {
    await post({ upserts: { exercises: [exercise(-1)], workouts: [workout(-1, 5)], sets: [set(-1, -1, 0, 0)] } });
    for (const path of ['/api/workouts/-1', '/api/exercises/-1']) {
      const res = await call(path);
      expect(res.status).toBe(200);
      expect(((await res.json()) as { sets: unknown[] }).sets).toHaveLength(1);
    }
  });

  it("keeps an exercise's blocks and same-time workouts apart in its history", async () => {
    const sets = [set(1, 1, 1, 0), set(2, 1, 0, 0), set(3, 2, 0, 0), set(4, 1, 0, 1), set(5, 2, 0, 1)];
    await post({ upserts: { exercises: [exercise(-1)], workouts: [workout(1, 5), workout(2, 5)], sets } });
    const body = (await (await call('/api/exercises/-1')).json()) as { sets: { id: number }[] };
    expect(body.sets.map((s) => s.id)).toEqual([3, 5, 2, 4, 1]);
  });
});
