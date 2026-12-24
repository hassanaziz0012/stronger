// Golden cases mirroring the Kotlin reference (Model.kt estimatedOneRepMax, SessionOps.kt countsVolume, Format.kt clean).
import { describe, expect, it } from 'vitest';
import type { Exercise, WorkoutSet } from '../web/src/api';
import { clean, countsVolume, formatCompact, formatOneRm, formatReps, formatSet, formatWeight, liftedKg, loadVolume, oneRm, prLabels, volume } from '../web/src/format';

const set = (o: Partial<WorkoutSet>): WorkoutSet => ({
  id: 1, workout_id: 1, exercise_id: 1, exercise_index: 0, set_index: 0, type: 'NORMAL', weight_kg: null, reps: null, seconds: null,
  distance_km: null, pr_mask: 0, superset_id: null, exercise_note: '', rest_seconds: null, rir: null, pause_reps: '[]', goal: null, goal_kg: null,
  machine_id: null, plates: null, goal_plates: null, ...o,
});
const ex = (tracking: Exercise['tracking'], equipment: string) => ({ tracking, equipment }) as Exercise;

describe('oneRm (Epley, straight reps only)', () => {
  it.each([
    [100, 1, 100],
    [100, 3, 110],
    [100, 30, 200],
    [60, 10, 80],
    [0, 5, 0],
    [100, 0, 0],
  ])('%s kg x %s reps = %s', (w, reps, want) => expect(oneRm(set({ weight_kg: w, reps }))).toBeCloseTo(want));

  it('ignores rest-pause reps', () => {
    expect(oneRm(set({ weight_kg: 100, reps: 10, pause_reps: '[3,2]' }))).toBeCloseTo(100 * (1 + 5 / 30));
    expect(oneRm(set({ weight_kg: 100, reps: 3, pause_reps: '[2]' }))).toBe(100);
  });

  it('copes with a missing weight or broken pause JSON', () => {
    expect(oneRm(set({ weight_kg: null, reps: 5 }))).toBe(0);
    expect(oneRm(set({ weight_kg: 100, reps: 3, pause_reps: 'not json' }))).toBeCloseTo(110);
  });
});

describe('countsVolume / liftedKg', () => {
  it('counts loaded weight x reps only', () => {
    expect(countsVolume(ex('WEIGHT_REPS', 'BARBELL'))).toBe(true);
    expect(countsVolume(ex('WEIGHT_REPS', 'WEIGHTED_BODYWEIGHT'))).toBe(true);
    expect(countsVolume(ex('WEIGHT_REPS', 'ASSISTED_BODYWEIGHT'))).toBe(false);
    expect(countsVolume(ex('REPS', 'REPS_ONLY'))).toBe(false);
    expect(countsVolume(undefined)).toBe(false);
  });

  it('leaves out warm-ups', () => {
    const e = ex('WEIGHT_REPS', 'BARBELL');
    expect(liftedKg(set({ weight_kg: 50, reps: 10 }), e)).toBe(500);
    expect(liftedKg(set({ weight_kg: 50, reps: 10, type: 'WARMUP' }), e)).toBe(0);
    expect(volume(set({ weight_kg: 50 }))).toBe(0);
  });
});

describe('formatReps', () => {
  it('shows straight reps then rest-pause reps', () => {
    expect(formatReps(set({ reps: 8 }))).toBe('8');
    expect(formatReps(set({ reps: 12, pause_reps: '[3,1]' }))).toBe('8+3+1');
    expect(formatReps(set({ reps: null }))).toBe('0');
  });
});

describe('number formatting', () => {
  it('trims trailing zeros', () => {
    expect(clean(80)).toBe('80');
    expect(clean(80.25)).toBe('80.25');
    expect(clean(80.25, 1)).toBe('80.3');
    expect(formatWeight(100, 'LB')).toBe('220.46');
    expect(formatWeight(null, 'KG')).toBe('');
    expect(formatOneRm(100, 'KG')).toBe('100');
  });

  it('compacts large numbers', () => {
    expect(formatCompact(950)).toBe('950');
    expect(formatCompact(12_345)).toBe('12.3k');
    expect(formatCompact(2_500_000)).toBe('2.5M');
  });

  it('names PR bits, including least assistance', () => {
    expect(prLabels(1 | 2)).toEqual(['Est. 1RM', 'Weight']);
    expect(prLabels(64)).toEqual(['Least assistance']);
  });
});

describe('plates on a machine', () => {
  const onMachine = (o: Partial<WorkoutSet>) => set({ machine_id: 1, reps: 10, ...o });

  it('reads in plates whatever the unit, with the weight once it is known', () => {
    expect(formatSet(onMachine({ plates: 7 }), 'WEIGHT_REPS', 'KG')).toBe('7 plates × 10');
    expect(formatSet(onMachine({ plates: 1 }), 'WEIGHT_REPS', 'LB')).toBe('1 plate × 10');
    expect(formatSet(onMachine({ plates: 7, weight_kg: 35 }), 'WEIGHT_REPS', 'KG')).toBe('7 plates (35 kg) × 10');
    expect(formatSet(set({ weight_kg: 35, reps: 10 }), 'WEIGHT_REPS', 'KG')).toBe('35 kg × 10');
  });

  it('works out the 1RM in plates, and volume only in kg', () => {
    const s = onMachine({ plates: 6, weight_kg: 30 });
    expect(oneRm(s)).toBeCloseTo(8);
    expect(loadVolume(s)).toBe(60);
    expect(liftedKg(s, ex('WEIGHT_REPS', 'MACHINE'))).toBe(300);
    expect(liftedKg(onMachine({ plates: 6 }), ex('WEIGHT_REPS', 'MACHINE'))).toBe(0);
  });
});
