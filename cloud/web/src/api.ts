// Shapes of the rows the Worker returns: the D1 mirror of the phone's database.

export type Tracking = 'WEIGHT_REPS' | 'REPS' | 'DURATION' | 'DISTANCE_DURATION';
export type SetType = 'NORMAL' | 'WARMUP' | 'DROP' | 'FAILURE';

export interface Exercise {
  id: number;
  name: string;
  body_part: string;
  equipment: string;
  tracking: Tracking;
  notes: string;
  is_custom: number;
  is_archived: number;
  rest_seconds: number | null;
  rep_min: number | null;
  rep_max: number | null;
  increment_kg: number | null;
  focus_metrics: string | null;
  /** The progression step you're on, or null. */
  current_progression_id: number | null;
  /** The machine it was last done on, counting plates, or null for kg. */
  current_machine_id: number | null;
}

/** A machine whose sets are counted in plates. */
export interface Machine {
  id: number;
  name: string;
  /** What one plate weighs, or null while that isn't known. */
  plate_kg: number | null;
  is_archived: number;
}

/** One step of an exercise's progression, easiest first by position. */
export interface Progression {
  id: number;
  exercise_id: number;
  position: number;
  name: string;
  notes: string;
  start_goal: number | null;
  advance_goal: number | null;
  is_archived: number;
}

export interface Workout {
  id: number;
  name: string;
  notes: string;
  started_at: number;
  ended_at: number;
  template_id: number | null;
  heart_rate_min: number | null;
  heart_rate_avg: number | null;
  heart_rate_max: number | null;
  /** Time paused, which doesn't count towards the duration (see `workoutMs`). */
  paused_ms: number | null;
}

export interface WorkoutSet {
  id: number;
  workout_id: number;
  exercise_id: number;
  exercise_index: number;
  set_index: number;
  type: SetType;
  /** On a machine: plates times what one weighs, or null while that isn't known. */
  weight_kg: number | null;
  reps: number | null;
  seconds: number | null;
  distance_km: number | null;
  pr_mask: number;
  superset_id: number | null;
  exercise_note: string;
  rest_seconds: number | null;
  rir: number | null;
  pause_reps: string;
  goal: number | null;
  goal_kg: number | null;
  /** The progression step the set was done at, or null. */
  progression_id: number | null;
  /** The machine the set was done on, measured in plates; null for a set in kg. */
  machine_id: number | null;
  plates: number | null;
  goal_plates: number | null;
}

export interface SetWithWorkout extends WorkoutSet {
  started_at: number;
  workout_name: string;
}

export interface Measurement {
  id: number;
  kind: string;
  taken_at: number;
  value: number;
  hc_id: string | null;
}

export interface HealthDay {
  id: number;
  date: string;
  steps: number | null;
  resting_heart_rate: number | null;
  sleep_minutes: number | null;
  sleep_start: number | null;
  sleep_end: number | null;
  exercise_minutes: number | null;
  heart_rate_min: number | null;
  heart_rate_avg: number | null;
  heart_rate_max: number | null;
  spo2: number | null;
  hrv_ms: number | null;
  active_kcal: number | null;
  distance_m: number | null;
  sleep_deep_minutes: number | null;
  sleep_light_minutes: number | null;
  sleep_rem_minutes: number | null;
  sleep_awake_minutes: number | null;
  /** Comma-separated <code><start epoch s>+<length s>; codes A awake, R REM, L light, D deep. */
  sleep_stages: string | null;
  source: string | null;
}

export interface HealthSession {
  id: number;
  hc_id: string;
  title: string;
  exercise_type: number;
  type_label: string;
  started_at: number;
  ended_at: number;
  source: string;
}

export interface TemplateSet {
  type?: SetType;
  weightKg?: number;
  /** Instead of weightKg, on the exercise's machine. */
  plates?: number;
  reps?: number;
  seconds?: number;
  distanceKm?: number;
}

export interface TemplateExercise {
  exerciseId: number;
  note?: string;
  restSeconds?: number;
  supersetId?: number;
  sets?: TemplateSet[];
  /** The section the exercise is in (the phone's SessionSection key), and its name. */
  sectionKey?: number;
  sectionName?: string;
  /** The machine its plates are counted on. */
  machineId?: number;
}

export interface Template {
  id: number;
  name: string;
  notes: string;
  exercises: string;
  created_at: number;
  last_used_at: number | null;
  position: number;
  is_pool: number;
  pool_draw: number | null;
}

export type Meta = Partial<Record<'unit' | 'weekly_goal' | 'seed_color' | 'last_sync_at' | 'app_version' | 'timezone' | 'first_day_of_week', string>>;

export interface Overview {
  totals: { workouts: number; duration_ms: number; first_at: number | null; sets: number; volume_kg: number };
  starts: number[];
  weight: { taken_at: number; value: number }[];
  records: SetWithWorkout[];
  meta: Meta;
}

export class Unauthorized extends Error {}

const TOKEN_KEY = 'token';
export const getToken = () => localStorage.getItem(TOKEN_KEY);
export const setToken = (t: string | null) => (t ? localStorage.setItem(TOKEN_KEY, t) : localStorage.removeItem(TOKEN_KEY));

export async function api<T>(path: string, token = getToken()): Promise<T> {
  const res = await fetch(`/api${path}`, { headers: { authorization: `Bearer ${token ?? ''}` } });
  if (res.status === 401) throw new Unauthorized('That token was not accepted.');
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error((body as { error?: string }).error ?? `Request failed (${res.status})`);
  return body as T;
}

// Small in-memory cache so going back to a page is instant; pages refetch in the background.
const cache = new Map<string, unknown>();
export const cached = <T>(path: string) => cache.get(path) as T | undefined;
export async function load<T>(path: string): Promise<T> {
  const v = await api<T>(path);
  cache.set(path, v);
  return v;
}
const onClear: (() => void)[] = [];
/** Runs [f] on sign-out, for module-level caches outside this file. */
export const onClearCache = (f: () => void) => { onClear.push(f); };
export const clearCache = () => { cache.clear(); onClear.forEach((f) => f()); };
