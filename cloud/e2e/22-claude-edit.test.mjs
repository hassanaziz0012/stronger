// Test 22: Claude edits my workout, then undoes it.
// Runs the real .claude/skills/stronger-data/scripts/stronger.py against the local Worker.
// A dry run changes nothing, --apply changes the workout, undo restores the exact original, and
// the read-only token is refused for edits.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { call, CLOUD_DIR, columnsOf, row, startWorker, TOKENS } from './harness.mjs';
import { BENCH, HEAVY_ID, loadHistory, UNUSED } from './data.mjs';

const PORT = Number(process.env.E2E_CLOUD_PORT_22 ?? 8792);
const SCRIPT = join(CLOUD_DIR, '..', '.claude', 'skills', 'stronger-data', 'scripts', 'stronger.py');
const HEAVY_FIRST_SET = 69; // fillers 1..34 own sets 1..68

test('22. Claude edits my workout, then undoes it', { timeout: 300_000 }, async (t) => {
  const worker = await startWorker(PORT);
  const scratch = mkdtempSync(join(tmpdir(), 'stronger-skill-e2e-'));
  t.after(async () => {
    await worker.stop();
    rmSync(scratch, { recursive: true, force: true });
  });
  const url = worker.url;
  await loadHistory(url);

  /** Runs the real script. Only made-up tokens; STRONGER_URL keeps it away from cloud/.secrets. */
  const skill = (args, { writeToken = TOKENS.edit } = {}) => {
    const r = spawnSync('python3', ['-I', SCRIPT, ...args], {
      encoding: 'utf8',
      timeout: 60_000,
      env: {
        PATH: process.env.PATH, HOME: scratch,
        STRONGER_URL: url, STRONGER_READ_TOKEN: TOKENS.read, STRONGER_WRITE_TOKEN: writeToken,
        STRONGER_CACHE: join(scratch, 'cache.db'),
      },
    });
    return { code: r.status, out: r.stdout, err: r.stderr };
  };
  /** The whole database as the Worker stores it, without the bookkeeping that changes on every write. */
  const snapshot = async () => {
    const { status, body } = await call(url, '/api/export', { token: TOKENS.read });
    assert.equal(status, 200);
    const { rev: _rev, last_sync_at: _sync, ...meta } = body.meta;
    return { meta, tables: body.tables };
  };
  const heavy = async () => {
    const { body } = await call(url, `/api/workouts/${HEAVY_ID}`, { token: TOKENS.read });
    return body;
  };
  const editLog = async () => (await call(url, '/api/edits', { token: TOKENS.read })).body.edits;

  const original = await snapshot();
  const originalHeavy = await heavy();
  assert.equal(originalHeavy.workout.name, 'Heavy Bench Day');
  assert.equal(originalHeavy.sets.length, 3);
  assert.deepEqual(await editLog(), []);

  const edit = JSON.stringify({
    upserts: {
      workouts: [{ id: HEAVY_ID, name: 'Heavy Bench Day (fixed)', notes: 'Typo fixed by Claude' }],
      sets: [
        { id: HEAVY_FIRST_SET, weight_kg: 102.5 },
        { workout_id: HEAVY_ID, exercise_id: BENCH, exercise_index: 0, set_index: 2, weight_kg: 90, reps: 8 },
      ],
    },
  });
  let editId;

  await t.test('the skill reads the workout it will edit', () => {
    const r = skill(['workout', String(HEAVY_ID)]);
    assert.equal(r.code, 0, r.err);
    assert.match(r.out, /# Heavy Bench Day \(id 35\)/);
    assert.match(r.out, /Notes: Felt strong/);
  });

  await t.test('a dry run shows the change and stores nothing', async () => {
    const r = skill(['edit', '--json', edit, '--note', 'e2e fix']);
    assert.equal(r.code, 0, r.err);
    assert.match(r.out, /~ change workouts 35: .*name: "Heavy Bench Day" -> "Heavy Bench Day \(fixed\)"/);
    assert.match(r.out, new RegExp(`~ change sets ${HEAVY_FIRST_SET}: weight_kg: 100 -> 102\\.5`));
    assert.match(r.out, /\+ add sets -\d+:/);
    assert.match(r.out, /dry run: nothing changed/);
    assert.deepEqual(await snapshot(), original, 'the database must be untouched');
    assert.deepEqual(await editLog(), [], 'a dry run is not logged');
  });

  await t.test('--apply changes the workout', async () => {
    const r = skill(['edit', '--json', edit, '--note', 'e2e fix', '--apply']);
    assert.equal(r.code, 0, r.err);
    const saved = r.out.match(/Saved as edit (\d+)/);
    assert.ok(saved, r.out);
    editId = Number(saved[1]);
    const now = await heavy();
    assert.equal(now.workout.name, 'Heavy Bench Day (fixed)');
    assert.equal(now.workout.notes, 'Typo fixed by Claude');
    assert.equal(now.sets.length, 4);
    assert.equal(now.sets.find((s) => s.id === HEAVY_FIRST_SET).weight_kg, 102.5);
    const added = now.sets.find((s) => s.id < 0);
    assert.ok(added, 'a new set with a negative id');
    assert.deepEqual([added.weight_kg, added.reps, added.type], [90, 8, 'NORMAL']);
    assert.notDeepEqual(await snapshot(), original);
    // What the skill itself reads next (it forgets its copy after an edit) shows the change too.
    const read = skill(['workout', String(HEAVY_ID)]);
    assert.equal(read.code, 0, read.err);
    assert.match(read.out, /# Heavy Bench Day \(fixed\) \(id 35\)/);
    const log = await editLog();
    assert.equal(log.length, 1);
    assert.equal(log[0].id, editId);
    assert.equal(log[0].note, 'e2e fix');
  });

  await t.test('the read-only token is refused for edits, previews and undo', async () => {
    const before = await snapshot();
    const refused = (args) => {
      const r = skill(args, { writeToken: TOKENS.read });
      assert.notEqual(r.code, 0, `${args.join(' ')} should fail`);
      assert.match(r.err, /HTTP 403: this token is read-only/);
      return r;
    };
    refused(['edit', '--json', edit]);
    refused(['edit', '--json', edit, '--apply']);
    refused(['undo', String(editId), '--apply']);
    assert.equal((await call(url, '/api/edit', { token: TOKENS.read, method: 'POST', body: JSON.parse(edit) })).status, 403);
    assert.equal((await call(url, '/api/undo', { token: TOKENS.read, method: 'POST', body: { edit_id: editId } })).status, 403);
    assert.deepEqual(await snapshot(), before, 'nothing changed');
    assert.equal((await editLog()).length, 1);
  });

  await t.test('an undo dry run changes nothing', async () => {
    const before = await snapshot();
    const r = skill(['undo', String(editId)]);
    assert.equal(r.code, 0, r.err);
    assert.match(r.out, /dry run: nothing changed/);
    assert.match(r.out, /- delete sets -\d+/);
    assert.deepEqual(await snapshot(), before);
    assert.equal((await editLog()).length, 1);
  });

  await t.test('undo restores the exact original', async () => {
    const r = skill(['undo', String(editId), '--apply']);
    assert.equal(r.code, 0, r.err);
    assert.match(r.out, new RegExp(`Edit ${editId} undone`));
    assert.deepEqual(await snapshot(), original, 'every table is back to what it was');
    assert.deepEqual(await heavy(), originalHeavy);
    const read = skill(['workout', String(HEAVY_ID)]);
    assert.match(read.out, /# Heavy Bench Day \(id 35\)/);
    const log = await editLog();
    assert.equal(log.length, 2, 'the undo is logged as an edit of its own');
    assert.equal(log.find((e) => e.id === editId).undone_by, log.find((e) => e.undo_of === editId).id);
  });

  await t.test('a workout Claude adds opens under its negative id', async () => {
    const start = Date.now() - 3_600_000;
    const r = skill(['edit', '--apply', '--json', JSON.stringify({
      upserts: {
        workouts: [{ _ref: 'w', name: 'Added by Claude', started_at: start, ended_at: start + 1_800_000 }],
        sets: [{ workout_id: '@w', exercise_id: BENCH, exercise_index: 0, set_index: 0, weight_kg: 60, reps: 8 }],
      },
    })]);
    assert.equal(r.code, 0, r.err);
    const { body } = await call(url, '/api/workouts?limit=100', { token: TOKENS.read });
    const added = body.workouts.find((w) => w.name === 'Added by Claude');
    assert.ok(added && added.id < 0, 'listed, with a negative id');
    const opened = await call(url, `/api/workouts/${added.id}`, { token: TOKENS.read });
    assert.equal(opened.status, 200);
    assert.equal(opened.body.workout.name, 'Added by Claude');
    assert.equal(opened.body.sets.length, 1);
    const undone = skill(['undo', r.out.match(/Saved as edit (\d+)/)[1], '--apply']);
    assert.equal(undone.code, 0, undone.err);
  });

  await t.test('the skill keeps plates on a machine apart from kg', async () => {
    const cols = await columnsOf(url);
    const machine = (plate_kg) => row(cols, 'machines', { id: 1, name: 'Black machine', plate_kg });
    const sets = (plateKg) => [
      row(cols, 'sets', { id: 900, workout_id: HEAVY_ID, exercise_id: UNUSED, exercise_index: 2, set_index: 0, weight_kg: 20, reps: 10 }),
      row(cols, 'sets', {
        id: 901, workout_id: HEAVY_ID, exercise_id: UNUSED, exercise_index: 3, set_index: 0, machine_id: 1, plates: 6, reps: 10, pr_mask: 3,
        weight_kg: plateKg == null ? null : 6 * plateKg,
      }),
    ];
    const send = async (plateKg) => {
      const { status, body } = await call(url, '/api/sync', { token: TOKENS.sync, method: 'POST', body: { upserts: { machines: [machine(plateKg)], sets: sets(plateKg) } } });
      assert.equal(status, 200, JSON.stringify(body));
    };
    const read = (...args) => {
      const r = skill([...args, '--refresh']);
      assert.equal(r.code, 0, r.err);
      return r.out;
    };
    await send(null);
    const page = read('exercise', 'Zottman Curl');
    assert.match(page, /## In kg/);
    assert.match(page, /## On Black machine, in plates \(plate weight not known\)/);
    assert.match(page, /Best e1RM 8 plates \(6 x 10/);
    assert.match(read('workout', String(HEAVY_ID)), /on Black machine[\s\S]*1\. 6 plates x 10 .*e1RM 8 plates/);
    await send(5);
    assert.match(read('exercise', 'Zottman Curl'), /one plate = 5 kg/);
    assert.match(read('workout', String(HEAVY_ID)), /6 plates \(30 kg\) x 10/);
  });
});
