import { useEffect, useState } from 'preact/hooks';
import { api, onClearCache, Unauthorized, type Workout, type WorkoutSet } from '../api';
import { formatMonth, mergeFirstPage, plural } from '../format';
import { ErrorCard, Loader, Masonry, Section, TopBar, useApp } from '../ui';
import { setsByWorkout, WorkoutCard } from './shared';

const PAGE = 30;
type Page = { workouts: Workout[]; sets: WorkoutSet[] };

// Kept between visits so coming back from a workout keeps your place.
type Saved = { workouts: Workout[]; sets: Map<number, WorkoutSet[]>; done: boolean };
let saved: Saved | null = null;
/** Counts sign-outs, so a request from before one doesn't bring the list back. */
let session = 0;
onClearCache(() => { saved = null; session++; });

/** [sets] with the page's workouts' sets replaced. */
function withSets(sets: Map<number, WorkoutSet[]> | undefined, p: Page): Map<number, WorkoutSet[]> {
  const out = new Map(sets);
  for (const w of p.workouts) out.delete(w.id);
  for (const [k, v] of setsByWorkout(p.sets)) out.set(k, v);
  return out;
}

export function History() {
  const { signOut } = useApp();
  const [state, setState] = useState(saved);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const show = (next: Saved) => { saved = next; setState(next); };

  const fail = (e: unknown) => {
    if (e instanceof Unauthorized) signOut();
    else setError((e as Error).message);
  };

  /** Fetches the newest page: the first visit's list, and on later ones what changed since. */
  const refresh = async () => {
    const at = session;
    setError(null);
    try {
      const p = await api<Page>(`/workouts?limit=${PAGE}`);
      if (at !== session) return;
      show({ ...mergeFirstPage(saved, p.workouts, PAGE), sets: withSets(saved?.sets, p) });
    } catch (e) {
      // With a saved list on screen, a failed background refresh stays quiet.
      if (!saved || e instanceof Unauthorized) fail(e);
    }
  };

  const more = async () => {
    const last = saved?.workouts[saved.workouts.length - 1];
    if (!last) return refresh();
    const at = session;
    setBusy(true); setError(null);
    try {
      const p = await api<Page>(`/workouts?limit=${PAGE}&before=${last.started_at}&before_id=${last.id}`);
      // The refresh may have replaced the list meanwhile; only append if it still ends where this page starts.
      if (at !== session || saved?.workouts[saved.workouts.length - 1]?.id !== last.id) return;
      const ids = new Set(p.workouts.map((w) => w.id));
      show({ workouts: [...saved.workouts.filter((w) => !ids.has(w.id)), ...p.workouts], sets: withSets(saved.sets, p), done: p.workouts.length < PAGE });
    } catch (e) {
      fail(e);
    } finally { setBusy(false); }
  };

  useEffect(() => { refresh(); }, []);

  const months: { label: string; workouts: Workout[] }[] = [];
  for (const w of state?.workouts ?? []) {
    const label = formatMonth(w.started_at);
    const last = months[months.length - 1];
    if (last?.label === label) last.workouts.push(w);
    else months.push({ label, workouts: [w] });
  }

  return (
    <>
      <TopBar title="History" />
      {error && <ErrorCard message={error} retry={() => more()} />}
      {!state && !error && <Loader />}
      {state && state.workouts.length === 0 && <div class="empty body-l">No workouts synced yet.</div>}
      {months.map((m) => (
        <div key={m.label}>
          <Section title={m.label} action={<span class="body-m muted">{plural(m.workouts.length, 'workout')}</span>} />
          <Masonry
            items={m.workouts}
            // A card is ~4 lines of header plus one per exercise row (at most 6, plus "+N more").
            weight={(w) => 4 + Math.min(exerciseCount(state!.sets.get(w.id)), 7)}
            render={(w) => <WorkoutCard key={w.id} workout={w} sets={state!.sets.get(w.id) ?? []} />}
          />
        </div>
      ))}
      {state && !state.done && (
        <div class="row" style="justify-content:center;margin-top:24px">
          <button class="btn tonal" disabled={busy} onClick={() => more()}>{busy ? 'Loading…' : 'Load older workouts'}</button>
        </div>
      )}
    </>
  );
}

const exerciseCount = (sets: WorkoutSet[] | undefined) => new Set((sets ?? []).map((s) => s.exercise_index)).size;
