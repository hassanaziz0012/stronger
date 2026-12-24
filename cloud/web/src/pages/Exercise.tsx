import { useState } from 'preact/hooks';
import type { Exercise, SetWithWorkout } from '../api';
import { LineChart } from '../charts';
import { BODY_PARTS, clean, EQUIPMENT, formatClock, formatDate, formatLoad, formatOneRm, formatSeconds, formatSet, fromKg, groupByWorkout, load, loadVolume, oneRm, plural, unitLabel, type LoadUnit } from '../format';
import { Async, ButtonGroup, Link, Section, Stat, TopBar, useApp, useLoad } from '../ui';
import { SetRows } from './Workout';

/** A per-workout number to chart. [kg] metrics are in kg, or plates on a machine, and are converted to the display unit before [fmt] sees them. */
type Metric = { key: string; label: string; per: (sets: SetWithWorkout[]) => number; kg?: boolean; fmt: (v: number, u: LoadUnit) => string };

const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
const max = (xs: number[]) => (xs.length ? Math.max(...xs) : 0);
const working = (sets: SetWithWorkout[]) => sets.filter((s) => s.type !== 'WARMUP');
const withReps = (sets: SetWithWorkout[]) => working(sets).filter((x) => (x.reps ?? 0) > 0);
const weightFmt = (v: number, u: LoadUnit) => `${clean(v, 1)} ${unitLabel(u)}`;

function metrics(e: Exercise): Metric[] {
  switch (e.tracking) {
    case 'WEIGHT_REPS':
      if (e.equipment === 'ASSISTED_BODYWEIGHT') {
        return [
          { key: 'assist', label: 'Least assistance', kg: true, per: (s) => { const w = withReps(s).map((x) => load(x) ?? 0); return w.length ? Math.min(...w) : 0; }, fmt: weightFmt },
          { key: 'reps', label: 'Reps', per: (s) => sum(working(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
        ];
      }
      return [
        { key: '1rm', label: 'Est. 1RM', kg: true, per: (s) => max(working(s).map(oneRm)), fmt: weightFmt },
        { key: 'weight', label: 'Max weight', kg: true, per: (s) => max(withReps(s).map((x) => load(x) ?? 0)), fmt: weightFmt },
        { key: 'volume', label: 'Volume', kg: true, per: (s) => sum(working(s).map(loadVolume)), fmt: (v, u) => `${Math.round(v).toLocaleString()} ${unitLabel(u)}` },
        { key: 'reps', label: 'Reps', per: (s) => sum(working(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
      ];
    case 'REPS':
      return [
        { key: 'best', label: 'Best set', per: (s) => max(working(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
        { key: 'total', label: 'Total reps', per: (s) => sum(working(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
      ];
    case 'DURATION':
      return [
        { key: 'best', label: 'Longest', per: (s) => max(working(s).map((x) => x.seconds ?? 0)), fmt: (v) => formatSeconds(Math.round(v)) },
        { key: 'total', label: 'Total time', per: (s) => sum(working(s).map((x) => x.seconds ?? 0)), fmt: (v) => formatClock(v) },
      ];
    default:
      return [
        { key: 'dist', label: 'Distance', per: (s) => sum(s.map((x) => x.distance_km ?? 0)), fmt: (v) => `${clean(v)} km` },
        { key: 'time', label: 'Time', per: (s) => sum(s.map((x) => x.seconds ?? 0)), fmt: (v) => formatClock(v) },
        { key: 'pace', label: 'Pace', per: (s) => { const d = sum(s.map((x) => x.distance_km ?? 0)); return d ? sum(s.map((x) => x.seconds ?? 0)) / d : 0; }, fmt: (v) => `${formatClock(v)} /km` },
      ];
  }
}

function Records({ e, sets, shownIn }: { e: Exercise; sets: SetWithWorkout[]; shownIn: LoadUnit }) {
  const { unit } = useApp();
  const w = working(sets);
  const best = (score: (s: SetWithWorkout) => number) => w.reduce<SetWithWorkout | undefined>((b, s) => (score(s) > (b ? score(b) : 0) ? s : b), undefined);
  const cards: [string, string, SetWithWorkout | undefined][] = [];
  if (e.tracking === 'WEIGHT_REPS' && e.equipment !== 'ASSISTED_BODYWEIGHT') {
    const r1 = best(oneRm), rw = best((s) => ((s.reps ?? 0) > 0 ? load(s) ?? 0 : 0)), rv = best(loadVolume);
    cards.push(['Est. 1RM', r1 ? `${formatOneRm(oneRm(r1), shownIn)} ${unitLabel(shownIn)}` : '–', r1]);
    cards.push([shownIn === 'PLATES' ? 'Most plates' : 'Heaviest', rw ? formatLoad(load(rw) ?? 0, shownIn) : '–', rw]);
    cards.push(['Best set volume', rv ? `${Math.round(fromKg(loadVolume(rv), shownIn)).toLocaleString()} ${unitLabel(shownIn)}` : '–', rv]);
  }
  if (e.tracking === 'WEIGHT_REPS' || e.tracking === 'REPS') {
    const rr = best((s) => s.reps ?? 0);
    cards.push(['Most reps', rr ? `${rr.reps}` : '–', rr]);
  }
  if (e.tracking === 'DURATION') { const r = best((s) => s.seconds ?? 0); cards.push(['Longest', r ? formatSeconds(r.seconds ?? 0) : '–', r]); }
  if (e.tracking === 'DISTANCE_DURATION') { const r = best((s) => s.distance_km ?? 0); cards.push(['Farthest', r ? `${clean(r.distance_km ?? 0)} km` : '–', r]); }
  return (
    <div class="grid stats">
      {cards.map(([label, value, s]) => (
        <Stat key={label} label={label} value={value} sub={s ? `${formatSet(s, e.tracking, unit, e.equipment)} · ${formatDate(s.started_at)}` : undefined} />
      ))}
    </div>
  );
}

/** Heaviest weight lifted for each rep count, and the est. 1RM it implies. */
function RepRecords({ sets, shownIn }: { sets: SetWithWorkout[]; shownIn: LoadUnit }) {
  const byReps = new Map<number, SetWithWorkout>();
  for (const s of working(sets)) {
    const r = s.reps ?? 0;
    if (r < 1 || r > 20 || !load(s)) continue;
    const cur = byReps.get(r);
    if (!cur || (load(s) ?? 0) > (load(cur) ?? 0)) byReps.set(r, s);
  }
  const rows = [...byReps.entries()].sort((a, b) => a[0] - b[0]);
  if (!rows.length) return null;
  return (
    <>
      <Section title="Rep records" />
      <div class="seg">
        {rows.map(([reps, s]) => (
          <Link key={reps} href={`/workouts/${s.workout_id}`}>
            <span class="lead">{reps}</span>
            <div class="grow">
              <div class="title-s num">{formatLoad(load(s) ?? 0, shownIn)} × {reps}</div>
              <div class="body-m muted">{formatDate(s.started_at)}</div>
            </div>
            <span class="body-m muted num">{formatOneRm(oneRm(s), shownIn)} 1RM</span>
          </Link>
        ))}
      </div>
    </>
  );
}

export function ExercisePage({ id }: { id: number }) {
  const { unit, machines } = useApp();
  const l = useLoad<{ exercise: Exercise; sets: SetWithWorkout[] }>(`/exercises/${id}`);
  const [metricKey, setMetricKey] = useState<string | null>(null);
  const [shown, setShown] = useState(10);
  const [picked, setPicked] = useState<string | null>(null);

  return (
    <Async l={l}>
      {({ exercise: e, sets: all }) => {
        // Sets in plates only compare with others on the same machine, so one machine (or kg) shows at a time.
        const on = (s: SetWithWorkout) => String(s.machine_id ?? 'kg');
        const places = [...new Set(all.map(on))].sort((a, b) => Number(b === 'kg') - Number(a === 'kg'));
        const now = String(e.current_machine_id ?? 'kg');
        const place = picked != null && places.includes(picked) ? picked : places.includes(now) ? now : places[0] ?? 'kg';
        const sets = all.filter((s) => on(s) === place);
        const shownIn: LoadUnit = place === 'kg' ? unit : 'PLATES';
        const ms = metrics(e);
        const metric = ms.find((m) => m.key === metricKey) ?? ms[0];
        const workouts = groupByWorkout(sets);
        const points = workouts
          .map((w) => ({ x: w.startedAt, y: metric.per(w.sets) }))
          .filter((p) => p.y > 0)
          .map((p) => ({ x: p.x, y: metric.kg ? fromKg(p.y, shownIn) : p.y }))
          .reverse();
        return (
          <>
            <TopBar title={e.name} backTo="/exercises" />
            <div class="row wrap" style="gap:8px;margin-bottom:16px">
              <span class="badge" style="background:var(--md-sys-color-secondary-container);color:var(--md-sys-color-on-secondary-container)">{BODY_PARTS[e.body_part] ?? e.body_part}</span>
              <span class="badge" style="background:var(--md-sys-color-secondary-container);color:var(--md-sys-color-on-secondary-container)">{EQUIPMENT[e.equipment] ?? e.equipment}</span>
              {e.rep_min != null && e.rep_max != null && <span class="badge">{e.rep_min}–{e.rep_max} reps</span>}
              <span class="body-m muted">{plural(workouts.length, 'workout')}</span>
            </div>
            {e.notes && <div class="card high body-l" style="margin-bottom:12px;white-space:pre-wrap">{e.notes}</div>}
            {(places.length > 1 || place !== 'kg') && (
              <div style="margin-bottom:12px">
                <ButtonGroup small value={place} onChange={setPicked} options={places.map((p) => [p, p === 'kg' ? `In ${unitLabel(unit)}` : machines.get(Number(p))?.name ?? 'Machine'] as [string, string])} />
              </div>
            )}
            {sets.length === 0 ? <div class="empty body-l">You haven't done this one yet.</div> : (
              <>
                <Records e={e} sets={sets} shownIn={shownIn} />
                <div class="card" style="margin-top:12px">
                  <div class="row between wrap" style="margin-bottom:12px">
                    <span class="title-m">Progress</span>
                    <ButtonGroup small value={metric.key} onChange={setMetricKey} options={ms.map((m) => [m.key, m.label] as [string, string])} />
                  </div>
                  <LineChart points={points} format={(y) => metric.fmt(y, shownIn)} />
                </div>
                {e.tracking === 'WEIGHT_REPS' && e.equipment !== 'ASSISTED_BODYWEIGHT' && <RepRecords sets={sets} shownIn={shownIn} />}
                <Section title="History" />
                <div class="grid two">
                  {workouts.slice(0, shown).map((w) => (
                    <div class="card" key={w.workoutId}>
                      <Link href={`/workouts/${w.workoutId}`} class="row between" style="margin-bottom:8px">
                        <span class="title-s">{w.name}</span>
                        <span class="body-m muted">{formatDate(w.startedAt)}</span>
                      </Link>
                      {w.sets.find((s) => s.exercise_note) && <p class="body-m muted" style="margin:0 0 8px">{w.sets.find((s) => s.exercise_note)!.exercise_note}</p>}
                      <SetRows sets={w.sets} tracking={e.tracking} equipment={e.equipment} />
                    </div>
                  ))}
                </div>
                {workouts.length > shown && (
                  <div class="row" style="justify-content:center;margin-top:24px">
                    <button class="btn tonal" onClick={() => setShown(shown + 20)}>Show more</button>
                  </div>
                )}
              </>
            )}
          </>
        );
      }}
    </Async>
  );
}
