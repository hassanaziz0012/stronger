import { beforeEach, describe, expect, it } from 'vitest';
import { KINDS } from '../worker/edit';
import worker from '../worker/index';
import { EDITABLE, TABLES } from '../worker/shared';
import { testDb } from './d1';

// Workers' crypto has timingSafeEqual; Node's doesn't.
Object.defineProperty(crypto.subtle, 'timingSafeEqual', {
  value: (a: ArrayBuffer, b: ArrayBuffer) => Buffer.from(a).equals(Buffer.from(b)),
  configurable: true,
});

const exercise = (id: number, extra = {}) => ({
  id, name: `Ex ${id}`, body_part: 'CHEST', equipment: 'BARBELL', tracking: 'WEIGHT_REPS', notes: '', is_custom: 0, is_archived: 0,
  rest_seconds: null, rep_min: null, rep_max: null, increment_kg: null, focus_metrics: null, current_progression_id: null, current_machine_id: null, ...extra,
});
const workout = (id: number, startedAt: number, extra = {}) => ({
  id, name: `W ${id}`, notes: '', started_at: startedAt, ended_at: startedAt + 1000, template_id: null,
  heart_rate_min: null, heart_rate_avg: null, heart_rate_max: null, paused_ms: 0, ...extra,
});
const set = (id: number, workoutId: number, extra = {}) => ({
  id, workout_id: workoutId, exercise_id: 1, exercise_index: 0, set_index: id, type: 'NORMAL', weight_kg: 50, reps: 5, seconds: null,
  distance_km: null, pr_mask: 0, superset_id: null, exercise_note: '', rest_seconds: null, rir: null, pause_reps: '[]', goal: null,
  goal_kg: null, progression_id: null, machine_id: null, plates: null, goal_plates: null, ...extra,
});
const measurement = (id: number, extra = {}) => ({ id, kind: 'WEIGHT', taken_at: 1000, value: 80, hc_id: null, ...extra });

let sqlite: ReturnType<typeof testDb>['sqlite'];
let env: { DB: D1Database; ASSETS: Fetcher; SYNC_TOKEN: string; READ_TOKEN: string; EDIT_TOKEN: string };

beforeEach(() => {
  const t = testDb();
  sqlite = t.sqlite;
  env = { DB: t.db, ASSETS: {} as Fetcher, SYNC_TOKEN: 'write', READ_TOKEN: 'read', EDIT_TOKEN: 'edit' };
});

const call = (path: string, token: string, init: RequestInit = {}) =>
  worker.fetch(new Request(`https://x.test${path}`, { ...init, headers: { authorization: `Bearer ${token}` } }), env);
const postTo = async (path: string, body: unknown, token: string) => {
  const res = await call(path, token, { method: 'POST', body: JSON.stringify(body) });
  return { status: res.status, body: (await res.json()) as any };
};
const sync = (body: unknown) => postTo('/api/sync', body, 'write');
const edit = (body: unknown, token = 'edit') => postTo('/api/edit', body, token);
const pull = async (since = 0) => (await (await call(`/api/changes?since=${since}`, 'write')).json()) as any;
const rows = (sql: string) => sqlite.prepare(sql).all();
const one = (sql: string) => sqlite.prepare(sql).get() as any;

describe('the edit API', () => {
  beforeEach(async () => {
    await sync({ upserts: { exercises: [exercise(1), exercise(2)], workouts: [workout(1, 1000)], sets: [set(1, 1), set(2, 1)], measurements: [measurement(1)] } });
  });

  it('knows the kind of every editable column', () => {
    for (const t of EDITABLE) expect(Object.keys(KINDS[t]).sort()).toEqual([...TABLES[t]].sort());
  });

  it('adds a workout with its sets under new negative ids, filling defaults', async () => {
    const res = await edit({
      note: 'logged from chat',
      upserts: {
        workouts: [{ _ref: 'w', name: 'Push', started_at: 5000, ended_at: 9000 }],
        sets: [
          { workout_id: '@w', exercise_id: 1, exercise_index: 0, set_index: 0, weight_kg: 60, reps: 8 },
          { workout_id: '@w', exercise_id: 1, exercise_index: 0, set_index: 1, weight_kg: 60, reps: 7, type: 'FAILURE' },
        ],
      },
    });
    expect(res.status).toBe(200);
    expect(res.body.edit_id).toBe(1);
    expect(rows('SELECT id, name, notes FROM workouts WHERE id < 0')).toEqual([{ id: -1, name: 'Push', notes: '' }]);
    expect(rows('SELECT id, workout_id, type, pause_reps, pr_mask FROM sets WHERE id < 0 ORDER BY id DESC')).toEqual([
      { id: -1, workout_id: -1, type: 'NORMAL', pause_reps: '[]', pr_mask: 0 },
      { id: -2, workout_id: -1, type: 'FAILURE', pause_reps: '[]', pr_mask: 0 },
    ]);
    // The next new row goes lower still, even after these are deleted.
    await edit({ deletes: { workouts: [-1] } });
    await edit({ upserts: { workouts: [{ name: 'Pull', started_at: 1, ended_at: 2 }] } });
    expect(rows('SELECT id FROM workouts WHERE id < 0')).toEqual([{ id: -2 }]);
  });

  it('changes only the fields given', async () => {
    const res = await edit({ upserts: { sets: [{ id: 1, weight_kg: 62.5 }] } });
    expect(res.status).toBe(200);
    expect(res.body.changes).toEqual([{ table: 'sets', id: 1, action: 'change', before: set(1, 1), after: set(1, 1, { weight_kg: 62.5 }) }]);
    expect(one('SELECT weight_kg, reps FROM sets WHERE id = 1')).toEqual({ weight_kg: 62.5, reps: 5 });
  });

  it('stores nothing on a dry run', async () => {
    const res = await edit({ dry_run: true, upserts: { sets: [{ id: 1, reps: 9 }] } });
    expect(res.body).toMatchObject({ dry_run: true, changes: [{ action: 'change', id: 1 }] });
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(5);
    expect(one('SELECT COUNT(*) AS n FROM edit_log').n).toBe(0);
  });

  it('sets tracking from equipment', async () => {
    await edit({ upserts: { exercises: [{ name: 'Plank', body_part: 'CORE', equipment: 'DURATION' }, { id: 2, equipment: 'CARDIO' }] } });
    expect(rows('SELECT id, tracking, is_custom FROM exercises WHERE id IN (-1, 2) ORDER BY id')).toEqual([
      { id: -1, tracking: 'DURATION', is_custom: 1 },
      { id: 2, tracking: 'DISTANCE_DURATION', is_custom: 0 },
    ]);
    const res = await edit({ upserts: { exercises: [{ id: 2, tracking: 'REPS' }] } });
    expect(res.status).toBe(400);
    expect(res.body.error).toContain('tracking follows equipment');
  });

  it('deletes a workout with its sets', async () => {
    const res = await edit({ deletes: { workouts: [1] } });
    expect(res.body.changes.map((c: any) => `${c.table} ${c.id}`)).toEqual(['sets 1', 'sets 2', 'workouts 1']);
    expect(one('SELECT COUNT(*) AS n FROM sets').n).toBe(0);
    expect(rows(`SELECT tbl, row_id, deleted FROM row_versions WHERE origin = 'cloud' ORDER BY tbl, row_id`)).toEqual([
      { tbl: 'sets', row_id: 1, deleted: 1 },
      { tbl: 'sets', row_id: 2, deleted: 1 },
      { tbl: 'workouts', row_id: 1, deleted: 1 },
    ]);
    expect(one(`SELECT deleted, origin FROM row_versions WHERE tbl = 'workouts' AND row_id = 1`)).toEqual({ deleted: 1, origin: 'cloud' });
  });

  it('refuses what would break the data, saying why', async () => {
    const refused = async (body: unknown, words: string) => {
      const res = await edit(body);
      expect(res.status).toBe(400);
      expect(res.body.error).toContain(words);
    };
    await refused({ upserts: { health_days: [{ id: 1 }] } }, 'Health Connect');
    await refused({ upserts: { nope: [{}] } }, 'unknown table');
    await refused({ upserts: { sets: [{ id: 1, colour: 'red' }] } }, 'no column colour');
    await refused({ upserts: { sets: [{ id: 1, type: 'HEAVY' }] } }, 'one of NORMAL');
    await refused({ upserts: { sets: [{ id: 1, reps: 2.5 }] } }, 'whole number');
    await refused({ upserts: { sets: [{ id: 99, reps: 2 }] } }, 'no row 99');
    await refused({ upserts: { sets: [{ id: 1, exercise_id: 42 }] } }, 'exercises 42');
    await refused({ upserts: { sets: [{ workout_id: '@nope', exercise_id: 1, exercise_index: 0, set_index: 0 }] } }, '@nope');
    await refused({ upserts: { workouts: [{ name: 'X', started_at: 5 }] } }, 'needs ended_at');
    await refused({ upserts: { workouts: [{ id: 1, ended_at: 1 }] } }, 'ends before');
    await refused({ deletes: { exercises: [1] } }, 'archive it');
    await refused({ upserts: { measurements: [{ kind: 'WEIGHT', taken_at: 1, value: 80, hc_id: 'x' }] } }, 'Health Connect');
    await refused({ upserts: { templates: [{ name: 'T', exercises: '{bad' }] } }, 'JSON array');
    await refused({ upserts: { sets: [{ id: 1, weight_kg: -5 }] } }, "can't be negative");
    await refused({ upserts: { workouts: [{ id: 1, notes: 'x'.repeat(2_000_000) }] } }, 'too much for one edit');
    expect(one('SELECT COUNT(*) AS n FROM edit_log').n).toBe(0);
  });

  it("leaves measurements from other apps to those apps", async () => {
    await sync({ upserts: { measurements: [measurement(2, { hc_id: 'hc-1' })] } });
    expect((await edit({ upserts: { measurements: [{ id: 2, value: 70 }] } })).body.error).toContain('Health Connect');
    expect((await edit({ deletes: { measurements: [2] } })).body.error).toContain('Health Connect');
    expect((await edit({ upserts: { measurements: [{ id: 1, value: 79.5 }] } })).status).toBe(200);
  });

  it('keeps both of two edits made at the same moment', async () => {
    const batch = env.DB.batch.bind(env.DB);
    // Slow enough that each reads before the other has stored.
    env.DB.batch = (async (statements: D1PreparedStatement[]) => {
      const out = await batch(statements);
      await new Promise((r) => setTimeout(r, 5));
      return out;
    }) as typeof env.DB.batch;
    const both = await Promise.all([81, 82].map((value) => edit({ upserts: { measurements: [{ kind: 'WEIGHT', taken_at: value, value }] } })));
    expect(both.map((r) => r.status)).toEqual([200, 200]);
    expect(rows('SELECT value FROM measurements WHERE id < 0 ORDER BY value')).toEqual([{ value: 81 }, { value: 82 }]);
  });

  it('deletes an exercise along with the only sets that use it', async () => {
    expect((await edit({ deletes: { exercises: [1], sets: [1] } })).status).toBe(400);
    expect((await edit({ deletes: { exercises: [1], sets: [1, 2] } }, 'edit')).status).toBe(200);
    await sync({ upserts: { exercises: [exercise(3)], workouts: [workout(3, 5)], sets: [set(3, 3, { exercise_id: 3 })] } });
    expect((await edit({ deletes: { exercises: [3], workouts: [3] } })).status).toBe(200);
  });

  it('lets an unused exercise go, and only the right tokens edit', async () => {
    expect((await edit({ deletes: { exercises: [2] } })).status).toBe(200);
    expect((await edit({ deletes: { measurements: [1] } }, 'write')).status).toBe(200);
    expect((await edit({}, 'read')).status).toBe(403);
    expect((await postTo('/api/sync', {}, 'edit')).status).toBe(403);
    expect((await call('/api/export', 'edit')).status).toBe(200);
  });

  it('undoes an edit, unless a row changed again since', async () => {
    const first = await edit({ upserts: { sets: [{ id: 1, reps: 9 }], workouts: [{ name: 'New', started_at: 1, ended_at: 2 }] }, deletes: { measurements: [1] } });
    const undone = await postTo('/api/undo', { edit_id: first.body.edit_id }, 'edit');
    expect(undone.status).toBe(200);
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(5);
    expect(one('SELECT COUNT(*) AS n FROM workouts WHERE id < 0').n).toBe(0);
    expect(rows('SELECT * FROM measurements')).toEqual([measurement(1)]);
    expect((await postTo('/api/undo', { edit_id: first.body.edit_id }, 'edit')).status).toBe(409);

    const second = await edit({ upserts: { sets: [{ id: 2, reps: 3 }] } });
    // The phone changes the same set afterwards.
    await sync({ upserts: { sets: [{ ...set(2, 1), reps: 4, _t: Date.now() + 60_000 }] } });
    const blocked = await postTo('/api/undo', { edit_id: second.body.edit_id }, 'edit');
    expect(blocked.status).toBe(409);
    expect(blocked.body.changed).toEqual(['sets 2']);
    expect((await postTo('/api/undo', { edit_id: second.body.edit_id, force: true }, 'edit')).status).toBe(200);
    expect(one('SELECT reps FROM sets WHERE id = 2').reps).toBe(5);

    const list = (await (await call('/api/edits', 'read')).json()) as any;
    expect(list.edits.map((e: any) => [e.id, e.undo_of, e.undone_by])).toEqual([[4, 3, null], [3, null, 4], [2, 1, null], [1, null, 2]]);
  });
});

describe('templates added or rewritten in an edit', () => {
  beforeEach(async () => {
    await sync({ upserts: { exercises: [exercise(1), exercise(2)] } });
  });

  const template = (exercises: unknown, extra = {}) => edit({ upserts: { templates: [{ name: 'T', exercises, ...extra }] } });

  it('takes what the phone and the skill write, keys or not, pools included', async () => {
    const entries = [{ exerciseId: 1 }, { key: 7, exerciseId: 2, sets: [{ weightKg: 60, reps: 8 }, { key: 9 }], sectionKey: 3, sectionName: 'Back' }];
    expect((await template(entries)).status).toBe(200);
    expect((await template(JSON.stringify(entries), { is_pool: true })).status).toBe(200);
    expect((await template([])).status).toBe(200);
    // An exercise added by the same edit counts.
    const res = await edit({ upserts: { exercises: [{ name: 'New', body_part: 'BACK', equipment: 'CABLE' }], templates: [{ name: 'T', exercises: [{ exerciseId: -1 }] }] } });
    expect(res.status).toBe(200);
  });

  it('refuses entries the phone could not read, saying why', async () => {
    const refused = async (exercises: unknown, words: string) => {
      const res = await template(exercises);
      expect(res.status).toBe(400);
      expect(res.body.error).toContain(words);
    };
    await refused([1], 'exercises[0] must be an object');
    await refused([{ exerciseId: 1 }, null], 'exercises[1] must be an object');
    await refused([{ sets: [] }], 'needs exerciseId');
    await refused([{ exerciseId: '1' }], 'needs exerciseId');
    await refused([{ exerciseId: 42 }], "exercises 42 doesn't exist");
    await refused([{ exerciseId: 1, sets: {} }], 'sets must be a list of objects');
    await refused([{ exerciseId: 1, sets: null }], 'sets must be a list of objects');
    await refused([{ exerciseId: 1, sets: [8] }], 'sets must be a list of objects');
    expect((await edit({ deletes: { exercises: [2] }, upserts: { templates: [{ name: 'T', exercises: [{ exerciseId: 2 }] }] } })).body.error).toContain("exercises 2 doesn't exist");
    expect(one('SELECT COUNT(*) AS n FROM templates').n).toBe(0);
  });
});

describe('undo', () => {
  beforeEach(async () => {
    await sync({ upserts: { exercises: [exercise(1)], workouts: [workout(1, 1000)], sets: [set(1, 1)] } });
  });

  const undo = (id: number, extra = {}) => postTo('/api/undo', { edit_id: id, ...extra }, 'edit');
  const state = () => ({
    rows: EDITABLE.map((t) => rows(`SELECT * FROM ${t} ORDER BY id`)),
    versions: rows('SELECT * FROM row_versions ORDER BY tbl, row_id'),
    log: rows('SELECT * FROM edit_log ORDER BY id'),
  });
  const refused = async (id: number, words: string) => {
    const before = state();
    for (const extra of [{}, { force: true }, { dry_run: true }]) {
      const res = await undo(id, extra);
      expect(res.status).toBe(409);
      expect(res.body.error).toContain(words);
    }
    expect(state()).toEqual(before);
  };
  const addExercise = () => edit({ upserts: { exercises: [{ name: 'New', body_part: 'BACK', equipment: 'CABLE' }] } });
  /** The phone logging a set after the edit. */
  const log = (extra: object) => sync({ upserts: { sets: [set(2, 1, extra)] } });

  it('keeps an added exercise that sets, templates or steps use', async () => {
    const added = await addExercise();
    await log({ exercise_id: -1 });
    await refused(added.body.edit_id, 'exercise -1 is used');
    await sync({ deletes: { sets: [2] } });
    await edit({ upserts: { templates: [{ name: 'T', exercises: [{ exerciseId: -1 }] }] } });
    await refused(added.body.edit_id, 'exercise -1 is used');
    await edit({ deletes: { templates: [-1] }, upserts: { progressions: [{ exercise_id: -1, position: 0, name: 'Easy' }] } });
    await refused(added.body.edit_id, 'exercise -1 is used');
    await edit({ deletes: { progressions: [-1] } });
    expect((await undo(added.body.edit_id)).status).toBe(200);
  });

  it('keeps an added machine or progression step that is in use', async () => {
    const machine = await edit({ upserts: { machines: [{ name: 'M' }] } });
    await log({ machine_id: -1, plates: 3 });
    await refused(machine.body.edit_id, 'machine -1 is in use');

    const step = await edit({ upserts: { progressions: [{ exercise_id: 1, position: 0, name: 'Easy' }] } });
    await edit({ upserts: { exercises: [{ id: 1, current_progression_id: -1 }] } });
    await refused(step.body.edit_id, 'progression step -1 is in use');
  });

  it('keeps an added workout that sets were logged to since', async () => {
    const added = await edit({ upserts: { workouts: [{ _ref: 'w', name: 'New', started_at: 1, ended_at: 2 }], sets: [{ workout_id: '@w', exercise_id: 1, exercise_index: 0, set_index: 0 }] } });
    await log({ workout_id: -1 });
    await refused(added.body.edit_id, "workout -1 has sets that weren't part of that edit (set 2)");
  });

  it('takes back rows that only use each other', async () => {
    const added = await edit({ upserts: {
      exercises: [{ _ref: 'e', name: 'New', body_part: 'BACK', equipment: 'CABLE', current_machine_id: '@m' }],
      machines: [{ _ref: 'm', name: 'M' }],
      workouts: [{ _ref: 'w', name: 'New', started_at: 1, ended_at: 2 }],
      sets: [
        { workout_id: '@w', exercise_id: '@e', exercise_index: 0, set_index: 0, machine_id: '@m', plates: 2 },
        // A set that was there before, moved onto the new exercise and machine: undo moves it back.
        { id: 1, exercise_id: '@e', machine_id: '@m' },
      ],
    } });
    const res = await undo(added.body.edit_id);
    expect(res.status).toBe(200);
    expect(rows('SELECT id FROM workouts')).toEqual([{ id: 1 }]);
    expect(rows('SELECT id, exercise_id, machine_id FROM sets')).toEqual([{ id: 1, exercise_id: 1, machine_id: null }]);
    expect(rows('SELECT id FROM exercises')).toEqual([{ id: 1 }]);
    expect(rows('SELECT id FROM machines')).toEqual([]);
  });

  it("won't put a set back into a workout that's gone", async () => {
    const gone = await edit({ deletes: { sets: [1] } });
    const workoutGone = await edit({ deletes: { workouts: [1] } });
    await refused(gone.body.edit_id, 'sets 1 belongs to workouts 1');
    expect((await undo(workoutGone.body.edit_id)).status).toBe(200);
    expect((await undo(gone.body.edit_id)).status).toBe(200);
    expect(one('SELECT COUNT(*) AS n FROM sets').n).toBe(1);
  });

  it('applies only once, even when asked twice at the same moment', async () => {
    const first = await edit({ upserts: { sets: [{ id: 1, reps: 9 }] } });
    const both = await Promise.all([undo(first.body.edit_id), undo(first.body.edit_id)]);
    expect(both.map((r) => r.status).sort()).toEqual([200, 409]);
    expect(both.find((r) => r.status === 409)!.body.error).toContain('already undone by edit 2');
    expect(rows('SELECT id, undo_of, undone_by FROM edit_log ORDER BY id')).toEqual([{ id: 1, undo_of: null, undone_by: 2 }, { id: 2, undo_of: 1, undone_by: null }]);
  });
});

describe('two-way sync', () => {
  beforeEach(async () => {
    await sync({ upserts: { exercises: [exercise(1)], workouts: [workout(1, 1000)], sets: [set(1, 1)] } });
  });

  it('hands cloud edits to the phone, and nothing the phone sent itself', async () => {
    const start = (await pull()).rev;
    expect((await pull()).changes).toEqual({});
    await edit({ upserts: { sets: [{ id: 1, reps: 6 }], workouts: [{ _ref: 'w', name: 'Legs', started_at: 1, ended_at: 2 }] }, deletes: {} });
    await edit({ deletes: { workouts: [-1] } });
    const got = await pull(start);
    expect(got.rev).toBe(start + 2);
    expect(got.changes.sets).toEqual([{ id: 1, t: expect.any(Number), deleted: false, row: set(1, 1, { reps: 6 }) }]);
    expect(got.changes.workouts).toEqual([{ id: -1, t: expect.any(Number), deleted: true, row: null }]);
    expect((await pull(got.rev)).changes).toEqual({});
  });

  it('keeps the newest change of a row, whichever side made it', async () => {
    await edit({ upserts: { sets: [{ id: 1, reps: 6 }] } });
    const t = (await pull()).changes.sets[0].t;

    // An older phone change loses, and the phone hears so.
    let res = await sync({ upserts: { sets: [{ ...set(1, 1), reps: 2, _t: t - 1 }] } });
    expect(res.body.skipped).toBe(1);
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(6);
    res = await sync({ deletes: { sets: [{ id: 1, _t: t - 1 }] } });
    expect(res.body.skipped).toBe(1);
    expect(one('SELECT COUNT(*) AS n FROM sets').n).toBe(1);

    // The phone sending the pulled row back (same time) is fine, and then it's the phone's again.
    res = await sync({ upserts: { sets: [{ ...set(1, 1), reps: 6, _t: t }] } });
    expect(res.body.skipped).toBe(0);
    expect(one(`SELECT origin FROM row_versions WHERE tbl = 'sets' AND row_id = 1`).origin).toBe('phone');

    // A newer phone change wins, as does one from an app without times.
    await sync({ upserts: { sets: [{ ...set(1, 1), reps: 7, _t: t + 5 }] } });
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(7);
    // Let the clock pass the t + 5 above, or a change stamped "now" is still the older one.
    while (Date.now() <= t + 10) await new Promise((r) => setTimeout(r, 2));
    await edit({ upserts: { sets: [{ id: 1, reps: 8 }] } });
    await sync({ upserts: { sets: [{ ...set(1, 1), reps: 9 }] } });
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(9);
  });

  it("won't let a deleted row come back with an older change", async () => {
    await edit({ deletes: { workouts: [1] } });
    const t = (await pull()).changes.workouts[0].t;
    const res = await sync({ upserts: { workouts: [{ ...workout(1, 1000), _t: t - 10 }], sets: [{ ...set(1, 1), _t: t - 10 }] } });
    expect(res.body.skipped).toBe(2);
    expect(one('SELECT COUNT(*) AS n FROM workouts').n).toBe(0);
  });

  it('refuses a reset that would wipe cloud edits the phone has not pulled', async () => {
    await edit({ upserts: { sets: [{ id: 1, reps: 6 }] } });
    const res = await sync({ reset: true, through_rev: 0 });
    expect(res.status).toBe(409);
    expect(res.body.code).toBe('unpulled');
    expect(one('SELECT COUNT(*) AS n FROM sets').n).toBe(1);
    const { rev } = await pull();
    expect((await sync({ reset: true, through_rev: rev })).status).toBe(200);
    expect(one('SELECT COUNT(*) AS n FROM sets').n).toBe(0);
  });

  it("takes the phone's rows over its own earlier ones, even when its clock was set back", async () => {
    const at = (_t: number, reps: number) => ({ upserts: { workouts: [{ ...workout(1, 1000), _t }], sets: [{ ...set(1, 1), reps, _t }] } });
    await sync(at(9_000_000, 5));
    expect((await sync(at(4_000, 6))).body.skipped).toBe(0);
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(6);
    // Sending everything again from an older backup leaves nothing out.
    const res = await sync({ reset: true, verify: true, ...at(3_000, 7) });
    expect(res.body.skipped).toBe(0);
    expect(res.body.counts).toMatchObject({ workouts: 1, sets: 1 });
  });

  it('takes a phone change made after it pulled the cloud one, whatever the times say', async () => {
    await edit({ upserts: { sets: [{ id: 1, reps: 6 }] } });
    const { rev, changes } = await pull();
    const res = await sync({ through_rev: rev, upserts: { sets: [{ ...set(1, 1), reps: 7, _t: changes.sets[0].t - 100 }] } });
    expect(res.body.skipped).toBe(0);
    expect(one('SELECT reps FROM sets WHERE id = 1').reps).toBe(7);
  });

  it('still syncs health data one way, with no versions', async () => {
    const day = { id: 20000, date: '2024-10-04', steps: 100 };
    const full = Object.fromEntries(TABLES.health_days.map((c) => [c, null]));
    expect((await sync({ upserts: { health_days: [{ ...full, ...day }] } })).status).toBe(200);
    expect(one(`SELECT COUNT(*) AS n FROM row_versions WHERE tbl = 'health_days'`).n).toBe(0);
    expect((await sync({ deletes: { health_days: [20000] } })).status).toBe(200);
  });

  it('keeps the rev to itself', async () => {
    const before = (await pull()).rev;
    await sync({ meta: { rev: '999', unit: 'kg' } });
    expect((await pull()).rev).toBe(before + 1);
  });
});

describe('plates on a machine', () => {
  const machine = (id: number, extra = {}) => ({ id, name: `Machine ${id}`, plate_kg: null, is_archived: 0, ...extra });
  const plateSet = (id: number, plates: number, extra = {}) => set(id, 1, { machine_id: 1, plates, weight_kg: null, ...extra });

  beforeEach(async () => {
    await sync({ upserts: { exercises: [exercise(1, { current_machine_id: 1 })], machines: [machine(1), machine(2)], workouts: [workout(1, 1000)], sets: [set(1, 1), plateSet(2, 7)] } });
  });

  it('keeps plates apart from kg, and in the volume once a plate has a weight', async () => {
    expect(rows('SELECT id, machine_id, plates, weight_kg FROM sets ORDER BY id')).toEqual([
      { id: 1, machine_id: null, plates: null, weight_kg: 50 },
      { id: 2, machine_id: 1, plates: 7, weight_kg: null },
    ]);
    const lifted = async () => ((await (await call('/api/overview', 'read')).json()) as any).totals.volume_kg;
    expect(await lifted()).toBe(250);
    await sync({ upserts: { machines: [machine(1, { plate_kg: 5 })], sets: [plateSet(2, 7, { weight_kg: 35 })] } });
    expect(await lifted()).toBe(250 + 175);
    expect(((await (await call('/api/exercises', 'read')).json()) as any).machines.map((m: any) => m.plate_kg)).toEqual([5, null]);
  });

  it('takes rows from an app that has never heard of plates', async () => {
    const { machine_id, plates, goal_plates, ...old } = set(3, 1);
    const { current_machine_id, ...oldExercise } = exercise(2);
    expect((await sync({ upserts: { exercises: [oldExercise], sets: [old] } })).status).toBe(200);
    expect(one('SELECT machine_id, plates FROM sets WHERE id = 3')).toEqual({ machine_id: null, plates: null });
  });

  it('adds a machine with its sets in one edit, and sends it to the phone', async () => {
    const start = (await pull()).rev;
    const res = await edit({ upserts: {
      machines: [{ _ref: 'm', name: 'Tall one', plate_kg: 7.5 }],
      sets: [{ workout_id: 1, exercise_id: 1, exercise_index: 1, set_index: 0, machine_id: '@m', plates: 4, reps: 8 }],
    } });
    expect(res.status).toBe(200);
    const got = await pull(start);
    expect(got.changes.machines[0].row).toEqual({ id: -1, name: 'Tall one', plate_kg: 7.5, is_archived: 0 });
    expect(got.changes.sets[0].row).toMatchObject({ machine_id: -1, plates: 4 });
  });

  it('refuses plates without a machine, and deleting a machine in use', async () => {
    expect((await edit({ upserts: { sets: [{ id: 1, plates: 7 }] } })).body.error).toContain('set machine_id too');
    expect((await edit({ upserts: { sets: [{ id: 1, machine_id: 42 }] } })).body.error).toContain('machines 42');
    expect((await edit({ deletes: { machines: [1] } })).body.error).toContain('archive it');
    await edit({ upserts: { templates: [{ name: 'T', exercises: [{ exerciseId: 1, machineId: 2 }] }] } });
    expect((await edit({ deletes: { machines: [2] } })).body.error).toContain('archive it');
    expect((await edit({ deletes: { machines: [2], templates: [-1] } })).status).toBe(200);
    expect((await edit({ upserts: { templates: [{ name: 'T', exercises: [{ exerciseId: 1, machineId: 2 }] }] } })).body.error).toContain('machines 2');
  });
});
