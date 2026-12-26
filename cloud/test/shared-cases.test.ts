// The cases in shared-cases.json, which the app's Kotlin tests read too.
import { describe, expect, it } from 'vitest';
import type { SetWithWorkout } from '../web/src/api';
import { smooth } from '../web/src/charts';
import { load, oneRm } from '../web/src/format';
import { isoDay, repRecords, weekStreak } from '../web/src/stats';
import cases from './shared-cases.json';

const set = (c: { type?: string; load: number; reps: number; pauses: number[] }) =>
  ({ type: c.type ?? 'NORMAL', weight_kg: c.load, reps: c.reps, pause_reps: JSON.stringify(c.pauses), machine_id: null }) as SetWithWorkout;

describe('shared cases', () => {
  it.each(cases.oneRm)('est. 1RM: $name', (c) => expect(oneRm(set(c))).toBeCloseTo(c.expected, 9));

  it.each(cases.smoothedTrend)('trend: $name', (c) => {
    const got = smooth(c.points.map((p) => ({ x: p.t, y: p.value })));
    expect(got).toHaveLength(c.expected.length);
    got.forEach((p, i) => expect(p.y).toBeCloseTo(c.expected[i], 9));
  });

  it.each(cases.weekStreak)('week streak: $name', (c) =>
    expect(weekStreak(c.workouts.map(isoDay), isoDay(c.today), c.firstDayOfWeek)).toBe(c.expected));

  it.each(cases.repRecords)('rep records: $name', (c) =>
    expect(Object.fromEntries(repRecords(c.sets.map(set), c.assisted).map(([n, s]) => [n, load(s)]))).toEqual(c.expected));
});
