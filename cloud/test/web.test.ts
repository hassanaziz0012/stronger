import { describe, expect, it } from 'vitest';
import type { WorkoutSet } from '../web/src/api';
import { trendChange } from '../web/src/charts';
import { mergeFirstPage } from '../web/src/format';
import { bestSet } from '../web/src/pages/shared';

const DAY = 86_400_000;

describe('trendChange', () => {
  const trend = [{ x: 0, y: 80 }, { x: 10 * DAY, y: 81 }];

  it('says nothing without a reading inside the period', () => {
    expect(trendChange(trend, 7, 20 * DAY)).toBeNull();
    expect(trendChange(trend, 30, 41 * DAY)).toBeNull();
  });

  it('compares the newest reading with the one the period starts from', () => {
    expect(trendChange(trend, 7, 12 * DAY)).toBe(1);
    expect(trendChange(trend, 30, 12 * DAY)).toBeNull();
  });
});

describe('bestSet', () => {
  const set = (id: number, weight_kg: number, reps: number, type = 'NORMAL') =>
    ({ id, weight_kg, reps, type, machine_id: null, pause_reps: '[]' }) as WorkoutSet;
  const sets = [set(1, 40, 8), set(2, 20, 6), set(3, 20, 8), set(4, 10, 8, 'WARMUP'), set(5, 0, 0)];

  it('picks the least assistance, then the most reps', () => {
    expect(bestSet(sets, 'ASSISTED_BODYWEIGHT')?.id).toBe(3);
  });

  it('picks the heaviest est. 1RM otherwise', () => {
    expect(bestSet(sets, 'BARBELL')?.id).toBe(1);
  });
});

describe("History's first page refreshed", () => {
  const w = (id: number, started_at = id) => ({ id, started_at });
  const ids = (r: { workouts: { id: number }[] }) => r.workouts.map((x) => x.id);
  const saved = { workouts: [w(6), w(5), w(4), w(3), w(2), w(1)], done: false };

  it('adds new workouts and keeps the older pages', () => {
    const r = mergeFirstPage(saved, [w(7), w(6), w(5)], 3);
    expect(ids(r)).toEqual([7, 6, 5, 4, 3, 2, 1]);
    expect(r.done).toBe(false);
  });

  it('drops deleted workouts and repeats none that moved', () => {
    expect(ids(mergeFirstPage(saved, [w(6), w(4), w(3)], 3))).toEqual([6, 4, 3, 2, 1]);
    // Workout 2 was moved to a later date: it shows once, where it is now.
    expect(ids(mergeFirstPage(saved, [w(2, 7), w(6), w(5)], 3))).toEqual([2, 6, 5, 4, 3, 1]);
  });

  it('starts over when there may be a gap, or the page is everything', () => {
    expect(ids(mergeFirstPage(saved, [w(12), w(11), w(10)], 3))).toEqual([12, 11, 10]);
    expect(mergeFirstPage(saved, [w(6), w(5)], 3)).toEqual({ workouts: [w(6), w(5)], done: true });
    expect(mergeFirstPage(null, [w(3), w(2), w(1)], 3).done).toBe(false);
  });
});
