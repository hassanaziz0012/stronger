import { useState } from 'preact/hooks';
import type { Exercise, SetWithWorkout } from '../api';
import { LineChart } from '../charts';
import { BODY_PARTS, clean, EQUIPMENT, formatClock, formatDate, formatOneRm, formatSeconds, formatSet, formatWeight, fromKg, groupByWorkout, oneRm, plural, unitLabel, volume, type Unit } from '../format';
import { Async, ButtonGroup, Link, Section, Stat, TopBar, useApp, useLoad } from '../ui';
import { SetRows } from './Workout';

/** A per-workout number to chart. [kg] metrics are converted to the display unit before [fmt] sees them. */
type Metric = { key: string; label: string; per: (sets: SetWithWorkout[]) => number; kg?: boolean; fmt: (v: number, u: Unit) => string };

const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
const max = (xs: number[]) => (xs.length ? Math.max(...xs) : 0);
const working = (sets: SetWithWorkout[]) => sets.filter((s) => s.type !== 'WARMUP');
const withReps = (sets: SetWithWorkout[]) => working(sets).filter((x) => (x.reps ?? 0) > 0);
const weightFmt = (v: number, u: Unit) => `${clean(v, 1)} ${unitLabel(u)}`;

function metrics(e: Exercise): Metric[] {
  switch (e.tracking) {
    case 'WEIGHT_REPS':
      if (e.equipment === 'ASSISTED_BODYWEIGHT') {
        return [
          { key: 'assist', label: 'Least assistance', kg: true, per: (s) => { const w = withReps(s).map((x) => x.weight_kg ?? 0); return w.length ? Math.min(...w) : 0; }, fmt: weightFmt },
          { key: 'reps', label: 'Reps', per: (s) => sum(working(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
        ];
      }
      return [
        { key: '1rm', label: 'Est. 1RM', kg: true, per: (s) => max(working(s).map(oneRm)), fmt: weightFmt },
        { key: 'weight', label: 'Max weight', kg: true, per: (s) => max(withReps(s).map((x) => x.weight_kg ?? 0)), fmt: weightFmt },
        { key: 'volume', label: 'Volume', kg: true, per: (s) => sum(working(s).map(volume)), fmt: (v, u) => `${Math.round(v).toLocaleString()} ${unitLabel(u)}` },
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

function Records({ e, sets }: { e: Exercise; sets: SetWithWorkout[] }) {
  const { unit } = useApp();
  const w = working(sets);
  const best = (score: (s: SetWithWorkout) => number) => w.reduce<SetWithWorkout | undefined>((b, s) => (score(s) > (b ? score(b) : 0) ? s : b), undefined);
  const cards: [string, string, SetWithWorkout | undefined][] = [];
  if (e.tracking === 'WEIGHT_REPS' && e.equipment !== 'ASSISTED_BODYWEIGHT') {
    const r1 = best(oneRm), rw = best((s) => ((s.reps ?? 0) > 0 ? s.weight_kg ?? 0 : 0)), rv = best(volume);
    cards.push(['Est. 1RM', r1 ? `${formatOneRm(oneRm(r1), unit)} ${unitLabel(unit)}` : '–', r1]);
    cards.push(['Heaviest', rw ? `${formatWeight(rw.weight_kg, unit)} ${unitLabel(unit)}` : '–', rw]);
    cards.push(['Best set volume', rv ? `${Math.round(fromKg(volume(rv), unit)).toLocaleString()} ${unitLabel(unit)}` : '–', rv]);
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
function RepRecords({ sets }: { sets: SetWithWorkout[] }) {
  const { unit } = useApp();
  const byReps = new Map<number, SetWithWorkout>();
  for (const s of working(sets)) {
    const r = s.reps ?? 0;
    if (r < 1 || r > 20 || !s.weight_kg) continue;
    const cur = byReps.get(r);
    if (!cur || (s.weight_kg ?? 0) > (cur.weight_kg ?? 0)) byReps.set(r, s);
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
              <div class="title-s num">{formatWeight(s.weight_kg, unit)} {unitLabel(unit)} × {reps}</div>
              <div class="body-m muted">{formatDate(s.started_at)}</div>
            </div>
            <span class="body-m muted num">{formatOneRm(oneRm(s), unit)} 1RM</span>
          </Link>
        ))}
      </div>
    </>
  );
}

export function ExercisePage({ id }: { id: number }) {
  const { unit } = useApp();
  const l = useLoad<{ exercise: Exercise; sets: SetWithWorkout[] }>(`/exercises/${id}`);
  const [metricKey, setMetricKey] = useState<string | null>(null);
  const [shown, setShown] = useState(10);

  return (
    <Async l={l}>
      {({ exercise: e, sets }) => {
        const ms = metrics(e);
        const metric = ms.find((m) => m.key === metricKey) ?? ms[0];
        const workouts = groupByWorkout(sets);
        const points = workouts
          .map((w) => ({ x: w.startedAt, y: metric.per(w.sets) }))
          .filter((p) => p.y > 0)
          .map((p) => ({ x: p.x, y: metric.kg ? fromKg(p.y, unit) : p.y }))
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
            {sets.length === 0 ? <div class="empty body-l">You haven't done this one yet.</div> : (
              <>
                <Records e={e} sets={sets} />
                <div class="card" style="margin-top:12px">
                  <div class="row between wrap" style="margin-bottom:12px">
                    <span class="title-m">Progress</span>
                    <ButtonGroup small value={metric.key} onChange={setMetricKey} options={ms.map((m) => [m.key, m.label] as [string, string])} />
                  </div>
                  <LineChart points={points} format={(y) => metric.fmt(y, unit)} />
                </div>
                {e.tracking === 'WEIGHT_REPS' && e.equipment !== 'ASSISTED_BODYWEIGHT' && <RepRecords sets={sets} />}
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
