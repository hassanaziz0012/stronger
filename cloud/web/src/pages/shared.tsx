import type { Workout, WorkoutSet } from '../api';
import { liftedKg, formatCompact, formatDate, formatDurationShort, formatSet, formatTime, fromKg, groupByExercise, load, oneRm, unitLabel, workoutMs } from '../format';
import { Icon } from '../icons';
import { Link, useApp } from '../ui';

/** The best set to show for an exercise: heaviest est. 1RM, else most reps/time/distance. Assisted: least help, then most reps. */
export function bestSet(sets: WorkoutSet[], equipment?: string): WorkoutSet | undefined {
  const work = sets.filter((s) => s.type !== 'WARMUP');
  const pool = work.length ? work : sets;
  if (equipment === 'ASSISTED_BODYWEIGHT') {
    // A set with no reps wasn't done, however little help it had.
    const done = pool.filter((s) => (s.reps ?? 0) > 0);
    return (done.length ? done : pool).slice().sort((a, b) => (load(a) ?? 0) - (load(b) ?? 0) || (b.reps ?? 0) - (a.reps ?? 0))[0];
  }
  const score = (s: WorkoutSet) => oneRm(s) * 1e6 + (s.distance_km ?? 0) * 1e4 + (s.seconds ?? 0) + (s.reps ?? 0);
  return pool.reduce<WorkoutSet | undefined>((b, s) => (!b || score(s) > score(b) ? s : b), undefined);
}

export function WorkoutCard({ workout, sets }: { workout: Workout; sets: WorkoutSet[] }) {
  const { unit, exercises } = useApp();
  const groups = groupByExercise(sets);
  const vol = sets.reduce((a, s) => a + liftedKg(s, exercises.get(s.exercise_id)), 0);
  const prs = sets.filter((s) => s.pr_mask).length;
  return (
    <Link href={`/workouts/${workout.id}`} class="card">
      <div class="row between" style="align-items:flex-start">
        <div class="grow">
          <div class="title-m">{workout.name}</div>
          <div class="body-m muted">{formatDate(workout.started_at)} · {formatTime(workout.started_at)}</div>
        </div>
        {prs > 0 && <span class="badge"><Icon name="trophy" size={16} filled />{prs}</span>}
      </div>
      <div class="row wrap body-m muted" style="gap:16px;margin:12px 0">
        <span class="row" style="gap:6px"><Icon name="timer" size={18} />{formatDurationShort(workoutMs(workout))}</span>
        {vol > 0 && <span class="row" style="gap:6px"><Icon name="fitness" size={18} />{formatCompact(fromKg(vol, unit))} {unitLabel(unit)}</span>}
        <span>{sets.length} sets</span>
      </div>
      <table class="sets body-m">
        <tbody>
          {groups.slice(0, 6).map((g) => {
            const e = exercises.get(g.exerciseId);
            const best = bestSet(g.sets, e?.equipment);
            return (
              <tr key={g.index}>
                <td>{g.sets.length} × {e?.name ?? 'Unknown exercise'}</td>
                <td class="r muted num">{best && e ? formatSet(best, e.tracking, unit, e.equipment) : ''}</td>
              </tr>
            );
          })}
          {groups.length > 6 && <tr><td class="muted">+{groups.length - 6} more</td><td /></tr>}
        </tbody>
      </table>
    </Link>
  );
}

/** Groups a page of sets by their workout. */
export function setsByWorkout(sets: WorkoutSet[]): Map<number, WorkoutSet[]> {
  const m = new Map<number, WorkoutSet[]>();
  for (const s of sets) {
    const list = m.get(s.workout_id);
    if (list) list.push(s);
    else m.set(s.workout_id, [s]);
  }
  for (const list of m.values()) list.sort((a, b) => a.exercise_index - b.exercise_index || a.set_index - b.set_index);
  return m;
}
