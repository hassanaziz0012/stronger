import { useState } from 'preact/hooks';
import type { Exercise, Machine, Progression, SetWithWorkout } from '../api';
import { LineChart } from '../charts';
import { BODY_PARTS, clean, EQUIPMENT, formatClock, formatCompact, formatDate, formatLoad, formatOneRm, formatSeconds, formatSet, fromKg, groupByWorkout, load, loadVolume, oneRm, plural, straightReps, unitLabel, type LoadUnit } from '../format';
import { ALL_STEPS, bestOneRm, bestWorkoutVolume, charted, filterSets, IN_KG, leastAssisted, maxBy, notWarmup, repRecords } from '../stats';
import { Async, ButtonGroup, Link, Section, Stat, TopBar, useApp, useLoad } from '../ui';
import { SetRows } from './Workout';

/**
 * A per-workout number to chart, null when the workout has nothing to show. [kg] metrics are in kg, or plates on a
 * machine, and are converted to the display unit before [fmt] sees them.
 */
type Metric = { key: string; label: string; per: (sets: SetWithWorkout[]) => number | null; kg?: boolean; fmt: (v: number, u: LoadUnit) => string };

const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);
const max = (xs: number[]) => (xs.length ? Math.max(...xs) : 0);
const weightFmt = (v: number, u: LoadUnit) => `${clean(v, 1)} ${unitLabel(u)}`;

function metrics(e: Exercise): Metric[] {
  switch (e.tracking) {
    case 'WEIGHT_REPS':
      if (e.equipment === 'ASSISTED_BODYWEIGHT') {
        return [
          { key: 'assist', label: 'Least assistance', kg: true, per: (s) => { const x = leastAssisted(charted(s)); return x ? load(x) : null; }, fmt: weightFmt },
          { key: 'reps', label: 'Reps', per: (s) => sum(charted(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
        ];
      }
      return [
        { key: '1rm', label: 'Est. 1RM', kg: true, per: (s) => max(charted(s).map(oneRm)), fmt: weightFmt },
        { key: 'weight', label: 'Max weight', kg: true, per: (s) => max(charted(s).map((x) => load(x) ?? 0)), fmt: weightFmt },
        { key: 'volume', label: 'Volume', kg: true, per: (s) => sum(notWarmup(s).map(loadVolume)), fmt: (v, u) => `${Math.round(v).toLocaleString()} ${unitLabel(u)}` },
        { key: 'reps', label: 'Reps', per: (s) => sum(charted(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
      ];
    case 'REPS':
      return [
        { key: 'best', label: 'Best set', per: (s) => max(charted(s).map(straightReps)), fmt: (v) => `${v} reps` },
        { key: 'total', label: 'Total reps', per: (s) => sum(charted(s).map((x) => x.reps ?? 0)), fmt: (v) => `${v} reps` },
      ];
    case 'DURATION':
      return [
        { key: 'best', label: 'Longest', per: (s) => max(charted(s).map((x) => x.seconds ?? 0)), fmt: (v) => formatSeconds(Math.round(v)) },
        { key: 'total', label: 'Total time', per: (s) => sum(charted(s).map((x) => x.seconds ?? 0)), fmt: (v) => formatClock(v) },
      ];
    default:
      return [
        { key: 'dist', label: 'Distance', per: (s) => sum(charted(s).map((x) => x.distance_km ?? 0)), fmt: (v) => `${clean(v)} km` },
        { key: 'time', label: 'Time', per: (s) => sum(charted(s).map((x) => x.seconds ?? 0)), fmt: (v) => formatClock(v) },
        { key: 'pace', label: 'Pace', per: (s) => { const w = charted(s), d = sum(w.map((x) => x.distance_km ?? 0)); return d ? sum(w.map((x) => x.seconds ?? 0)) / d : null; }, fmt: (v) => `${formatClock(v)} /km` },
      ];
  }
}

function Records({ e, sets, shownIn }: { e: Exercise; sets: SetWithWorkout[]; shownIn: LoadUnit }) {
  const { unit } = useApp();
  const w = notWarmup(sets);
  if (!w.length) return null;
  const assisted = e.equipment === 'ASSISTED_BODYWEIGHT';
  const cards: [string, string, SetWithWorkout | undefined][] = [];
  if (e.tracking === 'WEIGHT_REPS' && assisted) {
    const least = leastAssisted(w);
    if (least) cards.push(['Least assistance', formatLoad(load(least)!, shownIn), least]);
  } else if (e.tracking === 'WEIGHT_REPS') {
    const r1 = bestOneRm(w)!, rw = maxBy(w.filter((s) => (s.reps ?? 0) > 0), (s) => load(s) ?? 0), rv = maxBy(w, loadVolume)!;
    const workout = bestWorkoutVolume(sets)!;
    const total = (v: number) => `${formatCompact(fromKg(v, shownIn))} ${unitLabel(shownIn)}`;
    cards.push(['Est. 1RM', `${formatOneRm(oneRm(r1), shownIn)} ${unitLabel(shownIn)}`, r1]);
    if (rw) cards.push([shownIn === 'PLATES' ? 'Most plates' : 'Heaviest', formatLoad(load(rw) ?? 0, shownIn), rw]);
    cards.push(['Best set volume', total(loadVolume(rv)), rv]);
    cards.push(['Best workout volume', total(workout.volume), workout.set]);
  }
  if (e.tracking === 'WEIGHT_REPS' || e.tracking === 'REPS') {
    const rr = maxBy(w, straightReps)!;
    cards.push(['Most reps', `${straightReps(rr)}`, rr]);
  }
  if (e.tracking === 'DURATION') { const r = maxBy(w, (s) => s.seconds ?? 0)!; cards.push(['Longest', formatSeconds(r.seconds ?? 0), r]); }
  if (e.tracking === 'DISTANCE_DURATION') { const r = maxBy(w, (s) => s.distance_km ?? 0)!; cards.push(['Farthest', `${clean(r.distance_km ?? 0)} km`, r]); }
  return (
    <div class="grid stats">
      {cards.map(([label, value, s]) => (
        <Stat key={label} label={label} value={value} sub={s ? `${formatSet(s, e.tracking, unit, e.equipment)} · ${formatDate(s.started_at)}` : undefined} />
      ))}
    </div>
  );
}

/** Heaviest weight (assisted: least help) for each rep count, and the est. 1RM it implies. */
function RepRecords({ sets, shownIn, assisted }: { sets: SetWithWorkout[]; shownIn: LoadUnit; assisted: boolean }) {
  const rows = repRecords(sets, assisted);
  if (!rows.length) return null;
  return (
    <>
      <Section title="Rep records" />
      <div class="seg">
        {rows.map(([reps, s]) => (
          <Link key={reps} href={`/workouts/${s.workout_id}`}>
            <span class="lead">{reps}</span>
            <div class="grow">
              <div class="title-s num">{formatLoad(load(s) ?? 0, shownIn)}</div>
              <div class="body-m muted">{formatDate(s.started_at)}</div>
            </div>
            {!assisted && <span class="body-m muted num">{formatOneRm(oneRm(s), shownIn)} 1RM</span>}
          </Link>
        ))}
      </div>
    </>
  );
}

function Chips({ label, options, value, onPick }: { label: string; options: [number, string][]; value: number; onPick: (v: number) => void }) {
  return (
    <div class="chips" role="group" aria-label={label}>
      {options.map(([v, text]) => (
        <button key={v} class={`chip ${v === value ? 'on' : ''}`} aria-pressed={v === value} onClick={() => onPick(v)}>{text}</button>
      ))}
    </div>
  );
}

export function ExercisePage({ id }: { id: number }) {
  const { unit, machines } = useApp();
  const l = useLoad<{ exercise: Exercise; sets: SetWithWorkout[]; progressions?: Progression[] }>(`/exercises/${id}`);
  const [metricKey, setMetricKey] = useState<string | null>(null);
  const [shown, setShown] = useState(10);
  const [pickedStep, setStep] = useState<number | null>(null);
  const [pickedMachine, setMachine] = useState<number | null>(null);

  return (
    <Async l={l}>
      {({ exercise: e, sets: all, progressions = [] }) => {
        const f = filterSets(e, all, progressions, machines, pickedStep, pickedMachine);
        const { sets } = f;
        const shownIn: LoadUnit = f.machine === IN_KG ? unit : 'PLATES';
        const ms = metrics(e);
        const metric = ms.find((m) => m.key === metricKey) ?? ms[0];
        const workouts = groupByWorkout(sets);
        const points = workouts
          .flatMap((w) => { const y = metric.per(w.sets); return y == null ? [] : [{ x: w.startedAt, y: metric.kg ? fromKg(y, shownIn) : y }]; })
          .reverse();
        // With all steps together, each workout says which it was done at.
        const stepNames = (w: SetWithWorkout[]) => (f.step === ALL_STEPS
          ? [...new Set(w.map((s) => s.progression_id))].flatMap((id) => f.steps.find((p) => p.id === id)?.name ?? []).join(', ')
          : '');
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
            {f.steps.length > 0 && (
              <Chips label="Progression step" value={f.step} onPick={setStep}
                options={[[ALL_STEPS, 'All steps'], ...f.steps.map((p) => [p.id, p.id === e.current_progression_id ? `${p.name} (now)` : p.name] as [number, string])]} />
            )}
            {f.machines.length > 0 && (
              <Chips label="Machine" value={f.machine} onPick={setMachine}
                options={[
                  ...(f.showKg ? [[IN_KG, `In ${unitLabel(unit)}`] as [number, string]] : []),
                  ...f.machines.map((m: Machine) => [m.id, m.id === e.current_machine_id ? `${m.name} (now)` : m.name] as [number, string]),
                ]} />
            )}
            {sets.length === 0 ? <div class="empty body-l">{all.length ? 'Nothing logged here yet.' : "You haven't done this one yet."}</div> : (
              <>
                <Records e={e} sets={sets} shownIn={shownIn} />
                <div class="card" style="margin-top:12px">
                  <div class="row between wrap" style="margin-bottom:12px">
                    <span class="title-m">Progress</span>
                    <ButtonGroup small value={metric.key} onChange={setMetricKey} options={ms.map((m) => [m.key, m.label] as [string, string])} />
                  </div>
                  <LineChart points={points} format={(y) => metric.fmt(y, shownIn)} />
                </div>
                {e.tracking === 'WEIGHT_REPS' && <RepRecords sets={sets} shownIn={shownIn} assisted={e.equipment === 'ASSISTED_BODYWEIGHT'} />}
                <Section title="History" />
                <div class="grid two">
                  {workouts.slice(0, shown).map((w) => (
                    <div class="card" key={w.workoutId}>
                      <Link href={`/workouts/${w.workoutId}`} class="row between" style="margin-bottom:8px">
                        <span class="title-s">{w.name}</span>
                        <span class="body-m muted">{formatDate(w.startedAt)}</span>
                      </Link>
                      {stepNames(w.sets) && <div class="label-m primary" style="margin:0 0 8px">{stepNames(w.sets)}</div>}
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
