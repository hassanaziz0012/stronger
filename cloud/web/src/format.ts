// Display helpers, ported from the app's Format.kt so numbers read the same on both.
import type { Exercise, SetWithWorkout, Tracking, WorkoutSet } from './api';

export type Unit = 'KG' | 'LB';
export const LB_PER_KG = 2.2046226218;
/** What a set's load is shown in: the unit from settings, or plates on a machine, whose numbers show as they are. */
export type LoadUnit = Unit | 'PLATES';
export const unitLabel = (u: LoadUnit) => (u === 'PLATES' ? 'plates' : u === 'KG' ? 'kg' : 'lbs');
export const fromKg = (load: number, u: LoadUnit) => (u === 'LB' ? load * LB_PER_KG : load);

/** What records and progress go by, in the set's own unit: plates on a machine, else kg. As SetEntity.load in the app. */
export const load = (s: WorkoutSet) => (s.machine_id != null ? s.plates : s.weight_kg);
export const loadUnit = (s: WorkoutSet, u: Unit): LoadUnit => (s.machine_id != null ? 'PLATES' : u);

export function clean(v: number, decimals = 2): string {
  const f = 10 ** decimals;
  const r = Math.round(v * f) / f;
  return String(r);
}

export const formatWeight = (kg: number | null, u: LoadUnit) => (kg == null ? '' : clean(fromKg(kg, u), 2));
export const formatOneRm = (kg: number, u: LoadUnit) => clean(fromKg(kg, u), 1);

/** A weight or a number of plates with its unit: "62.5 kg", "1 plate". */
export const formatLoad = (v: number, u: LoadUnit) => `${formatWeight(v, u)} ${u === 'PLATES' && v === 1 ? 'plate' : unitLabel(u)}`;

export function formatCompact(v: number): string {
  if (v >= 1_000_000) return `${clean(v / 1_000_000, 1)}M`;
  if (v >= 10_000) return `${clean(v / 1_000, 1)}k`;
  return Math.round(v).toLocaleString();
}

export function formatClock(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  const pad = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${m}:${pad(sec)}`;
}

/** How long a workout took, without its pauses. */
export const workoutMs = (w: { started_at: number; ended_at: number; paused_ms: number | null }) => Math.max(0, w.ended_at - w.started_at - (w.paused_ms ?? 0));

export function formatDurationShort(ms: number): string {
  const totalMin = Math.floor(ms / 60_000);
  const h = Math.floor(totalMin / 60), m = totalMin % 60;
  if (h > 0 && m > 0) return `${h}h ${m}m`;
  if (h > 0) return `${h}h`;
  return `${m}m`;
}

export const formatSeconds = (sec: number) => (sec >= 60 ? formatClock(sec) : `${sec}s`);

export const pauseReps = (s: WorkoutSet): number[] => {
  try { return JSON.parse(s.pause_reps || '[]'); } catch { return []; }
};
/** Reps before the first rest-pause: what records go by. As SetEntity.straightReps in the app. */
export const straightReps = (s: WorkoutSet) => Math.max(0, (s.reps ?? 0) - pauseReps(s).reduce((a, b) => a + b, 0));

export function formatReps(s: WorkoutSet): string {
  const total = s.reps ?? 0;
  const p = pauseReps(s);
  if (!p.length) return String(total);
  return [straightReps(s), ...p].join('+');
}

export function formatSet(s: WorkoutSet, tracking: Tracking, u: Unit, equipment?: string): string {
  switch (tracking) {
    case 'WEIGHT_REPS': {
      const sign = equipment === 'ASSISTED_BODYWEIGHT' ? '−' : equipment === 'WEIGHTED_BODYWEIGHT' ? '+' : '';
      // On a machine the kg follow in brackets, once a plate's weight is known.
      const weighs = s.machine_id != null && s.weight_kg != null ? ` (${formatLoad(s.weight_kg, u)})` : '';
      return `${sign}${formatLoad(load(s) ?? 0, loadUnit(s, u))}${weighs} × ${formatReps(s)}`;
    }
    case 'REPS': return `${formatReps(s)} reps`;
    case 'DURATION': return formatSeconds(s.seconds ?? 0);
    case 'DISTANCE_DURATION': return `${clean(s.distance_km ?? 0)} km · ${formatClock(s.seconds ?? 0)}`;
  }
}

/** In the unit of [load]. Epley, single reps are their own max; goes by reps before any rest-pause. Copied in Kotlin (Model.kt `estimatedOneRepMax`); change both. */
export function oneRm(s: WorkoutSet): number {
  const w = load(s) ?? 0;
  const reps = straightReps(s);
  if (reps <= 0 || w <= 0) return 0;
  return reps === 1 ? w : w * (1 + reps / 30);
}

export const volume = (s: WorkoutSet) => (s.weight_kg ?? 0) * (s.reps ?? 0);
/** [load] times reps, to compare sets of one exercise on one machine. */
export const loadVolume = (s: WorkoutSet) => (load(s) ?? 0) * (s.reps ?? 0);

/**
 * Volume that means something: weight × reps on loaded exercises, not assistance. Same rule as
 * countsVolume() in the app's SessionOps.kt and /api/overview in the Worker: change them together.
 */
export const countsVolume = (e?: Exercise) => !!e && e.tracking === 'WEIGHT_REPS' && e.equipment !== 'ASSISTED_BODYWEIGHT';

/** Volume lifted in a set under [countsVolume]; warm-ups don't count. */
export const liftedKg = (s: WorkoutSet, e?: Exercise) => (countsVolume(e) && s.type !== 'WARMUP' ? volume(s) : 0);

export const PR_LABELS: [number, string][] = [[2, 'Est. 1RM'], [1, 'Weight'], [64, 'Least assistance'], [4, 'Volume'], [8, 'Reps'], [16, 'Duration'], [32, 'Distance']];
export const prLabels = (mask: number) => PR_LABELS.filter(([bit]) => mask & bit).map(([, l]) => l);

export const SET_SHORT: Record<string, string> = { NORMAL: '', WARMUP: 'W', DROP: 'D', FAILURE: 'F' };

export const BODY_PARTS: Record<string, string> = {
  CHEST: 'Chest', BACK: 'Back', SHOULDERS: 'Shoulders', ARMS: 'Arms', LEGS: 'Legs', CORE: 'Core',
  FULL_BODY: 'Full Body', CARDIO: 'Cardio', OLYMPIC: 'Olympic', OTHER: 'Other',
};

export const EQUIPMENT: Record<string, string> = {
  BARBELL: 'Barbell', DUMBBELL: 'Dumbbell', MACHINE: 'Machine', CABLE: 'Cable', KETTLEBELL: 'Kettlebell', BAND: 'Band',
  WEIGHTED_BODYWEIGHT: 'Weighted bodyweight', ASSISTED_BODYWEIGHT: 'Assisted bodyweight', REPS_ONLY: 'Reps only',
  DURATION: 'Duration', CARDIO: 'Cardio', OTHER: 'Other',
};

export const MEASURES: { kind: string; label: string; length?: boolean }[] = [
  { kind: 'WEIGHT', label: 'Body weight' }, { kind: 'BODY_FAT', label: 'Body fat' },
  { kind: 'WAIST', label: 'Waist', length: true }, { kind: 'CHEST', label: 'Chest', length: true },
  { kind: 'SHOULDERS', label: 'Shoulders', length: true }, { kind: 'ARMS', label: 'Arms', length: true },
  { kind: 'THIGHS', label: 'Thighs', length: true }, { kind: 'CALVES', label: 'Calves', length: true },
  { kind: 'HIPS', label: 'Hips', length: true }, { kind: 'NECK', label: 'Neck', length: true },
];

export function measureToDisplay(kind: string, value: number, u: Unit): number {
  if (kind === 'WEIGHT') return fromKg(value, u);
  if (kind !== 'BODY_FAT' && u === 'LB') return value / 2.54;
  return value;
}

export function measureUnit(kind: string, u: Unit): string {
  if (kind === 'WEIGHT') return unitLabel(u);
  if (kind === 'BODY_FAT') return '%';
  return u === 'LB' ? 'in' : 'cm';
}

export function formatMeasure(kind: string, value: number, u: Unit): string {
  const n = clean(measureToDisplay(kind, value, u), 1);
  return kind === 'BODY_FAT' ? `${n}%` : `${n} ${measureUnit(kind, u)}`;
}

// ---- Dates ----

// Dates are the phone's (meta.timezone), as in the app; the browser's own zone without one.
let zone: string | undefined;
let parts: Intl.DateTimeFormat | undefined;
export function setZone(z?: string) {
  zone = z;
  parts = undefined;
  try { new Intl.DateTimeFormat('en-US', { timeZone: z }); } catch { zone = undefined; }
}

const dayMs = 86_400_000;

function clockParts(t: number): Record<string, number> {
  parts ??= new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', hourCycle: 'h23' });
  return Object.fromEntries(parts.formatToParts(t).map((p) => [p.type, Number(p.value)]));
}

/** The calendar date of an instant, as days since 1970-01-01: stepping by days and weeks can't trip over DST. */
export function dayOf(t: number): number {
  const p = clockParts(t);
  return Date.UTC(p.year, p.month - 1, p.day) / dayMs;
}

/** Minutes after local midnight. */
export const minutesOfDay = (t: number) => { const p = clockParts(t); return p.hour * 60 + p.minute; };

/** meta.first_day_of_week: ISO day number, 1 Monday to 7 Sunday. */
export const firstDayOfWeek = (v?: string) => (/^[1-7]$/.test(v ?? '') ? Number(v) : 1);

/** The first day (as [dayOf]) of the week [day] is in. Day 0 was a Thursday, ISO day 4. */
export const weekOf = (day: number, first = 1) => day - ((((day + 4 - first) % 7) + 7) % 7);

export const fmt = (t: number, o: Intl.DateTimeFormatOptions) => new Date(t).toLocaleString(undefined, { timeZone: zone, ...o });
/** Formats a [dayOf] number. */
export const fmtDay = (day: number, o: Intl.DateTimeFormatOptions) => fmt(day * dayMs, { ...o, timeZone: 'UTC' });
export const formatDate = (t: number) => fmt(t, { weekday: 'short', month: 'short', day: 'numeric', year: fmt(t, { year: 'numeric' }) === fmt(Date.now(), { year: 'numeric' }) ? undefined : 'numeric' });
export const formatTime = (t: number) => fmt(t, { hour: 'numeric', minute: '2-digit' });
export const formatMonth = (t: number) => fmt(t, { month: 'long', year: 'numeric' });

export function relativeDay(t: number, now = Date.now()): string {
  const days = dayOf(now) - dayOf(t);
  if (days <= 0) return 'Today';
  if (days === 1) return 'Yesterday';
  if (days < 7) return `${days} days ago`;
  if (days < 14) return 'Last week';
  if (days < 60) return `${Math.floor(days / 7)} weeks ago`;
  if (days < 365) return `${Math.floor(days / 30)} months ago`;
  return fmt(t, { month: 'short', day: 'numeric', year: 'numeric' });
}

export const plural = (n: number, word: string, many = word + 's') => `${n.toLocaleString()} ${n === 1 ? word : many}`;

/**
 * History's saved list with a freshly fetched first [page] (newest first, as the server orders them). The page replaces
 * everything down to its last workout, so edits and deletions there show; older loaded pages are kept below it.
 */
export function mergeFirstPage<T extends { id: number; started_at: number }>(
  saved: { workouts: T[]; done: boolean } | null, page: T[], pageSize: number,
): { workouts: T[]; done: boolean } {
  const last = page[page.length - 1];
  const older = (w: T) => w.started_at < last.started_at || (w.started_at === last.started_at && w.id < last.id);
  const whole = { workouts: page, done: page.length < pageSize };
  // With nothing saved as new as the page's end, workouts could be missing in between: start over.
  if (whole.done || !saved || !saved.workouts.some((w) => !older(w))) return whole;
  const ids = new Set(page.map((w) => w.id));
  const rest = saved.workouts.filter((w) => older(w) && !ids.has(w.id));
  return rest.length ? { workouts: [...page, ...rest], done: saved.done } : whole;
}

/** Sets grouped by exercise in workout order. */
export function groupByExercise<T extends WorkoutSet>(sets: T[]): { exerciseId: number; index: number; sets: T[] }[] {
  const out: { exerciseId: number; index: number; sets: T[] }[] = [];
  for (const s of sets) {
    const last = out[out.length - 1];
    if (last && last.index === s.exercise_index && last.exerciseId === s.exercise_id) last.sets.push(s);
    else out.push({ exerciseId: s.exercise_id, index: s.exercise_index, sets: [s] });
  }
  return out;
}

/** History sets grouped by workout, newest first (they arrive that way). */
export function groupByWorkout(sets: SetWithWorkout[]): { workoutId: number; startedAt: number; name: string; sets: SetWithWorkout[] }[] {
  const out: { workoutId: number; startedAt: number; name: string; sets: SetWithWorkout[] }[] = [];
  for (const s of sets) {
    const last = out[out.length - 1];
    if (last && last.workoutId === s.workout_id) last.sets.push(s);
    else out.push({ workoutId: s.workout_id, startedAt: s.started_at, name: s.workout_name, sets: [s] });
  }
  return out;
}
