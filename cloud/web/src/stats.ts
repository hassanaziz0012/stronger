// The app's records, filters and averages, ported so both show the same figures: Weeks.kt, HealthHistory.kt and
// ui/exercises/ExercisesScreen.kt. cloud/test/shared-cases.json holds cases both sides are tested against.
import type { Exercise, HealthDay, Machine, Progression, SetWithWorkout } from './api';
import { load, loadVolume, oneRm, straightReps, weekOf } from './format';

/** Weeks in a row with a workout, counting back from this one, or from last week while this one is empty. */
export function weekStreak(workoutDays: number[], today: number, first = 1): number {
  const weeks = new Set(workoutDays.map((d) => weekOf(d, first)));
  let week = weekOf(today, first);
  if (!weeks.has(week)) week -= 7;
  let n = 0;
  while (weeks.has(week)) { n++; week -= 7; }
  return n;
}

/** The first item with the highest [score], like Kotlin's maxByOrNull. */
export const maxBy = <T>(xs: T[], score: (x: T) => number) => xs.reduce<T | undefined>((b, x) => (b === undefined || score(x) > score(b) ? x : b), undefined);

export const notWarmup = <T extends SetWithWorkout>(sets: T[]) => sets.filter((s) => s.type !== 'WARMUP');
/** What a workout is charted by: its working sets, or everything when it was all warm-ups. */
export const charted = <T extends SetWithWorkout>(sets: T[]) => { const w = notWarmup(sets); return w.length ? w : sets; };

/** The set with the least help, among those done. */
export const leastAssisted = (sets: SetWithWorkout[]) => maxBy(sets.filter((s) => (s.reps ?? 0) > 0 && load(s) != null), (s) => -load(s)!);

/** For each rep count, the set with the most weight (assisted: the least help) that reached it. */
export function repRecords(sets: SetWithWorkout[], assisted: boolean): [number, SetWithWorkout][] {
  const work = notWarmup(sets);
  const out: [number, SetWithWorkout][] = [];
  for (let reps = 1; reps <= 12; reps++) {
    const reached = work.filter((s) => straightReps(s) >= reps);
    const best = assisted ? maxBy(reached.filter((s) => load(s) != null), (s) => -load(s)!) : maxBy(reached, (s) => load(s) ?? 0);
    if (best && (assisted || (load(best) ?? 0) > 0)) out.push([reps, best]);
  }
  return out;
}

/** The most volume one workout had, in [load] units. [sets] come newest first. */
export function bestWorkoutVolume(sets: SetWithWorkout[]): { volume: number; set: SetWithWorkout } | undefined {
  const by = new Map<number, { volume: number; set: SetWithWorkout }>();
  for (const s of sets) {
    const w = by.get(s.workout_id) ?? { volume: 0, set: s };
    if (s.type !== 'WARMUP') w.volume += loadVolume(s);
    by.set(s.workout_id, w);
  }
  return maxBy([...by.values()], (w) => w.volume);
}

export const bestOneRm = (sets: SetWithWorkout[]) => maxBy(sets, oneRm);

// ---- The exercise page's step and machine filters ----

export const ALL_STEPS = 0;
export const IN_KG = 0;

const countsPlates = (e: Exercise) => ['MACHINE', 'CABLE', 'ASSISTED_BODYWEIGHT', 'OTHER'].includes(e.equipment);

/**
 * Sets at different steps or on different machines don't compare, so one shows at a time: what was picked, else the
 * one you're on. [pickedStep] and [pickedMachine] are null until picked.
 */
export function filterSets(
  e: Exercise, all: SetWithWorkout[], progressions: Progression[], machines: Map<number, Machine>,
  pickedStep: number | null, pickedMachine: number | null,
) {
  // Steps worth filtering by: those you can pick, and removed ones that still have workouts.
  const used = new Set(all.map((s) => s.progression_id));
  const steps = progressions.filter((p) => !p.is_archived || used.has(p.id)).sort((a, b) => a.position - b.position);
  const hasStep = (id: number | null) => steps.some((p) => p.id === id);
  const step = pickedStep === ALL_STEPS || hasStep(pickedStep) ? pickedStep!
    : hasStep(e.current_progression_id) ? e.current_progression_id! : ALL_STEPS;

  const inUse = countsPlates(e) ? e.current_machine_id ?? null : null;
  const ids = new Set([...all.map((s) => s.machine_id), inUse]);
  const shownMachines = [...ids].flatMap((id) => (id != null && machines.has(id) ? [machines.get(id)!] : []))
    .sort((a, b) => (a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1));
  const hasMachine = (id: number | null) => shownMachines.some((m) => m.id === id);
  const machine = pickedMachine === IN_KG || hasMachine(pickedMachine) ? pickedMachine!
    : hasMachine(inUse) ? inUse! : IN_KG;

  return {
    steps, step, machines: shownMachines, machine,
    showKg: inUse == null || all.some((s) => s.machine_id == null),
    sets: all.filter((s) => (s.machine_id ?? IN_KG) === machine && (step === ALL_STEPS || s.progression_id === step)),
  };
}

// ---- Health ----

/** A health day's date as days since 1970-01-01 (the phone's epoch day). */
export const isoDay = (date: string) => Date.parse(`${date}T00:00:00Z`) / 86_400_000;

/**
 * The days of the last [span] a figure is averaged and charted over, without missing or zero values. An [ongoing]
 * figure grows through the day, so its window ends yesterday. As healthSummary in the app.
 */
export function healthWindow(days: HealthDay[], value: (d: HealthDay) => number | null, today: number, span: number, ongoing = false) {
  const end = ongoing ? today - 1 : today;
  return days.flatMap((d) => {
    const day = isoDay(d.date), v = value(d);
    return day > end - span && day <= end && v != null && v > 0 ? [{ day, value: v }] : [];
  });
}
