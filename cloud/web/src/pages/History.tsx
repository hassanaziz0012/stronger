import { useEffect, useState } from 'preact/hooks';
import { api, onClearCache, Unauthorized, type Workout, type WorkoutSet } from '../api';
import { formatMonth, plural } from '../format';
import { ErrorCard, Loader, Masonry, Section, TopBar, useApp } from '../ui';
import { setsByWorkout, WorkoutCard } from './shared';

const PAGE = 30;
type Page = { workouts: Workout[]; sets: WorkoutSet[] };

// Kept between visits so coming back from a workout keeps your place.
let saved: { workouts: Workout[]; sets: Map<number, WorkoutSet[]>; done: boolean } | null = null;
onClearCache(() => { saved = null; });

export function History() {
  const { signOut } = useApp();
  const [state, setState] = useState(saved);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const more = async (reset = false) => {
    setBusy(true); setError(null);
    const prev = reset ? null : state;
    const lastWorkout = prev?.workouts[prev.workouts.length - 1];
    const cursor = lastWorkout ? `&before=${lastWorkout.started_at}&before_id=${lastWorkout.id}` : '';
    try {
      const p = await api<Page>(`/workouts?limit=${PAGE}${cursor}`);
      const sets = new Map(prev?.sets ?? []);
      for (const [k, v] of setsByWorkout(p.sets)) sets.set(k, v);
      const next = { workouts: [...(prev?.workouts ?? []), ...p.workouts], sets, done: p.workouts.length < PAGE };
      saved = next;
      setState(next);
    } catch (e) {
      if (e instanceof Unauthorized) signOut();
      else setError((e as Error).message);
    } finally { setBusy(false); }
  };

  useEffect(() => { if (!saved) more(true); }, []);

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
