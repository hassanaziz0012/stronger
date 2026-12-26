import { afterAll, describe, expect, it } from 'vitest';
import type { Exercise, HealthDay, Machine, Progression, SetWithWorkout } from '../web/src/api';
import { dayOf, firstDayOfWeek, formatTime, minutesOfDay, relativeDay, setZone } from '../web/src/format';
import { ALL_STEPS, bestWorkoutVolume, charted, filterSets, healthWindow, IN_KG, isoDay, leastAssisted } from '../web/src/stats';

const set = (o: Partial<SetWithWorkout>) =>
  ({ workout_id: 1, type: 'NORMAL', weight_kg: 10, reps: 5, pause_reps: '[]', progression_id: null, machine_id: null, plates: null, ...o }) as SetWithWorkout;
const exercise = (o: Partial<Exercise> = {}) => ({ equipment: 'MACHINE', current_progression_id: null, current_machine_id: null, ...o }) as Exercise;
const step = (id: number, position: number, is_archived = 0) => ({ id, position, is_archived, name: `Step ${id}` }) as Progression;
const machines = new Map([[5, { id: 5, name: 'B' } as Machine], [6, { id: 6, name: 'a' } as Machine]]);

describe('filterSets', () => {
  const steps = [step(2, 1), step(1, 0), step(3, 2, 1), step(4, 3, 1)];
  const sets = [set({ progression_id: 1 }), set({ progression_id: 2 }), set({ progression_id: 3 }), set({})];
  const run = (e: Exercise, s: number | null = null, m: number | null = null, all = sets) => filterSets(e, all, steps, machines, s, m);

  it('offers live steps and removed ones with workouts, in order', () => {
    expect(run(exercise()).steps.map((p) => p.id)).toEqual([1, 2, 3]);
  });

  it('shows the step you are on until you pick', () => {
    const e = exercise({ current_progression_id: 2 });
    expect(run(e).step).toBe(2);
    expect(run(e).sets).toEqual([sets[1]]);
    expect(run(e, ALL_STEPS).sets).toEqual(sets);
    expect(run(e, 1).sets).toEqual([sets[0]]);
    // A step that's gone, or none at all, falls back.
    expect(run(e, 99).step).toBe(2);
    expect(run(exercise()).step).toBe(ALL_STEPS);
  });

  it('works without progressions', () => {
    expect(filterSets(exercise({ current_progression_id: 2 }), sets, [], machines, null, null).sets).toEqual(sets);
  });

  it('keeps machines apart, on the one in use, within the step', () => {
    const all = [set({ machine_id: 5, progression_id: 1 }), set({ machine_id: 5, progression_id: 2 }), set({ progression_id: 1 })];
    const e = exercise({ current_machine_id: 5, current_progression_id: 1 });
    expect(run(e, null, null, all).sets).toEqual([all[0]]);
    expect(run(e, null, IN_KG, all).sets).toEqual([all[2]]);
    expect(run(exercise({ current_machine_id: 6 }), null, null, all).machines.map((m) => m.id)).toEqual([6, 5]);
    // Barbells aren't counted in plates, whatever is stored.
    expect(run(exercise({ equipment: 'BARBELL', current_machine_id: 6 }), null, null, all).machine).toBe(IN_KG);
    expect(run(exercise({ current_machine_id: 5 }), null, null, [all[0]]).showKg).toBe(false);
  });
});

describe('records', () => {
  it('charts warm-ups only when a workout has nothing else', () => {
    const warm = set({ type: 'WARMUP' }), work = set({});
    expect(charted([warm, work])).toEqual([work]);
    expect(charted([warm])).toEqual([warm]);
  });

  it('counts no help as the least assistance, and only sets with reps', () => {
    expect(leastAssisted([set({ weight_kg: 10 }), set({ weight_kg: 0 }), set({ weight_kg: 5 })])?.weight_kg).toBe(0);
    expect(leastAssisted([set({ reps: 0 })])).toBeUndefined();
  });

  it('adds up each workout, leaving out warm-ups', () => {
    const r = bestWorkoutVolume([set({ workout_id: 2 }), set({ workout_id: 1 }), set({ workout_id: 1 }), set({ workout_id: 2, type: 'WARMUP', reps: 50 })]);
    expect(r?.volume).toBe(100);
    expect(r?.set.workout_id).toBe(1);
  });
});

describe('healthWindow', () => {
  const day = (date: string, steps: number | null) => ({ date, steps }) as HealthDay;
  const days = [day('2026-03-01', 500), day('2026-03-02', 0), day('2026-03-03', 700), day('2026-03-04', 100)];
  const today = isoDay('2026-03-04');
  const values = (span: number, ongoing: boolean) => healthWindow(days, (d) => d.steps, today, span, ongoing).map((p) => p.value);

  it('leaves out zeros, and today for running totals', () => {
    expect(values(30, false)).toEqual([500, 700, 100]);
    expect(values(30, true)).toEqual([500, 700]);
    expect(values(3, true)).toEqual([500, 700]);
    expect(values(2, true)).toEqual([700]);
  });
});

describe("dates in the phone's zone", () => {
  afterAll(() => setZone(undefined));

  it('goes by the calendar there, across a DST change', () => {
    setZone('America/New_York');
    // 2026-03-08 is 23 hours long there.
    expect(dayOf(Date.parse('2026-03-08T04:30:00Z'))).toBe(isoDay('2026-03-07'));
    expect(dayOf(Date.parse('2026-03-09T03:30:00Z'))).toBe(isoDay('2026-03-08'));
    expect(relativeDay(Date.parse('2026-03-07T17:00:00Z'), Date.parse('2026-03-09T04:30:00Z'))).toBe('2 days ago');
    expect(minutesOfDay(Date.parse('2026-03-09T04:05:00Z'))).toBe(5);
    setZone('Asia/Karachi');
    expect(dayOf(Date.parse('2026-03-07T20:00:00Z'))).toBe(isoDay('2026-03-08'));
    expect(formatTime(Date.parse('2026-03-07T20:00:00Z'))).toMatch(/1:00|01:00/);
  });

  it('falls back to its own zone for one it does not know', () => {
    setZone('Not/AZone');
    expect(dayOf(new Date(2026, 0, 2, 12).getTime())).toBe(isoDay('2026-01-02'));
  });

  it('starts weeks on Monday unless told', () => {
    expect([undefined, '', '0', '7', '6'].map(firstDayOfWeek)).toEqual([1, 1, 1, 7, 6]);
  });
});
