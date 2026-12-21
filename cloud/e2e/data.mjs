// The training history both cloud tests load through POST /api/sync. Deterministic, so tests can
// state exact numbers: 35 workouts, 71 sets, 35,700 kg lifted, 35 hours trained.
import { call, columnsOf, row, TOKENS } from './harness.mjs';

const HOUR = 3_600_000;
const DAY = 86_400_000;

export const BENCH = 1, SQUAT = 2, PLANK = 3, UNUSED = 4;
export const HEAVY_ID = 35;
export const FILLERS = 34;

export async function loadHistory(url) {
  const cols = await columnsOf(url);
  const r = (t, v) => row(cols, t, v);
  const now = Date.now();
  const today = Math.floor(now / DAY);

  const exercises = [
    r('exercises', { id: BENCH, name: 'Bench Press (Barbell)', body_part: 'CHEST', equipment: 'BARBELL', tracking: 'WEIGHT_REPS' }),
    r('exercises', { id: SQUAT, name: 'Squat (Barbell)', body_part: 'LEGS', equipment: 'BARBELL', tracking: 'WEIGHT_REPS' }),
    r('exercises', { id: PLANK, name: 'Plank', body_part: 'CORE', equipment: 'DURATION', tracking: 'DURATION' }),
    r('exercises', { id: UNUSED, name: 'Zottman Curl', body_part: 'ARMS', equipment: 'DUMBBELL', tracking: 'WEIGHT_REPS' }),
  ];

  // Workout 35 is the newest, "Heavy Bench Day". Workouts 1..34 are "Filler NN", NN days ago.
  const workouts = [];
  const sets = [];
  let setId = 1;
  const addSet = (workout, ex, exIdx, idx, weight, reps, extra = {}) =>
    sets.push(r('sets', { id: setId++, workout_id: workout, exercise_id: ex, exercise_index: exIdx, set_index: idx, weight_kg: weight, reps, ...extra }));
  for (let d = 1; d <= FILLERS; d++) {
    const id = d; // id d is "Filler d", d days ago
    const start = now - d * DAY - 3 * HOUR;
    workouts.push(r('workouts', { id, name: `Filler ${String(d).padStart(2, '0')}`, started_at: start, ended_at: start + HOUR }));
    addSet(id, BENCH, 0, 0, 50, 10);
    addSet(id, BENCH, 0, 1, 50, 10);
  }
  const start = now - 3 * HOUR;
  workouts.push(r('workouts', { id: HEAVY_ID, name: 'Heavy Bench Day', notes: 'Felt strong', started_at: start, ended_at: start + HOUR }));
  addSet(HEAVY_ID, BENCH, 0, 0, 100, 5, { pr_mask: 3 }); // weight + est. 1RM records
  addSet(HEAVY_ID, BENCH, 0, 1, 100, 5);
  addSet(HEAVY_ID, SQUAT, 1, 0, 140, 5);

  const upserts = {
    exercises,
    workouts,
    sets,
    measurements: [
      r('measurements', { id: 1, kind: 'WEIGHT', taken_at: now - 10 * DAY, value: 80.5 }),
      r('measurements', { id: 2, kind: 'WEIGHT', taken_at: now - 1 * DAY, value: 81 }),
    ],
    templates: [
      r('templates', {
        id: 1, name: 'Push Day', created_at: now - 30 * DAY,
        exercises: JSON.stringify([{ exerciseId: BENCH, sets: [{ weightKg: 60, reps: 8 }, { weightKg: 60, reps: 8 }, { weightKg: 60, reps: 8 }] }]),
      }),
    ],
    health_days: [8000, 10000, 12000].map((steps, i) => {
      const day = today - (2 - i);
      return r('health_days', { id: day, date: new Date(day * DAY).toISOString().slice(0, 10), steps });
    }),
    health_sessions: [
      r('health_sessions', { id: 1, hc_id: 'e2e-run', title: 'Evening Jog', exercise_type: 56, type_label: 'Running', started_at: now - 5 * HOUR, ended_at: now - 5 * HOUR + 45 * 60_000, source: 'e2e' }),
    ],
  };
  const res = await call(url, '/api/sync', {
    token: TOKENS.sync, method: 'POST',
    body: { upserts, meta: { unit: 'KG', weekly_goal: '3', timezone: 'UTC', app_version: 'e2e' }, verify: true },
  });
  if (res.status !== 200) throw new Error(`/api/sync answered ${res.status}: ${JSON.stringify(res.body)}`);
  return { counts: res.body.counts, workouts: workouts.length, sets: sets.length };
}
