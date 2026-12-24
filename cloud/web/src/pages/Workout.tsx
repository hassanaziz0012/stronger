import type { Workout, WorkoutSet } from '../api';
import { loadUnit, liftedKg, formatCompact, formatDate, formatDurationShort, formatOneRm, formatSet, formatTime, fromKg, groupByExercise, oneRm, prLabels, SET_SHORT, unitLabel, workoutMs } from '../format';
import { Icon } from '../icons';
import { Async, Link, Stat, TopBar, useApp, useLoad } from '../ui';

/** Numbers working sets 1, 2, 3… and labels the rest by type, like the app. */
function setLabels(sets: WorkoutSet[]): string[] {
  let n = 0;
  return sets.map((s) => (s.type === 'WARMUP' ? 'W' : s.type === 'NORMAL' ? String(++n) : (++n, SET_SHORT[s.type])));
}

export function SetRows({ sets, tracking, equipment }: { sets: WorkoutSet[]; tracking: string; equipment?: string }) {
  const { unit } = useApp();
  const labels = setLabels(sets);
  return (
    <table class="sets body-m">
      <tbody>
        {sets.map((s, i) => (
          <tr key={s.id}>
            <td class="n"><span class={`set-n ${SET_SHORT[s.type]}`}>{labels[i]}</span></td>
            <td class="num">
              <span class="body-l">{formatSet(s, tracking as never, unit, equipment)}</span>
              {s.rir != null && <span class="muted"> · {s.rir >= 4 ? '4+' : s.rir} RIR</span>}
            </td>
            <td class="r muted num">
              {s.pr_mask ? <span class="pr label-m" title={prLabels(s.pr_mask).join(', ')}><Icon name="trophy" size={16} filled />{prLabels(s.pr_mask)[0]}</span>
                : tracking === 'WEIGHT_REPS' && oneRm(s) > 0 && equipment !== 'ASSISTED_BODYWEIGHT' ? `${formatOneRm(oneRm(s), loadUnit(s, unit))} 1RM` : ''}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

export function WorkoutPage({ id }: { id: number }) {
  const { unit, exercises, machines } = useApp();
  const l = useLoad<{ workout: Workout; sets: WorkoutSet[] }>(`/workouts/${id}`);
  return (
    <Async l={l}>
      {({ workout: w, sets }) => {
        const groups = groupByExercise(sets);
        const vol = sets.reduce((a, s) => a + liftedKg(s, exercises.get(s.exercise_id)), 0);
        const prs = sets.filter((s) => s.pr_mask).length;
        return (
          <>
            <TopBar title={w.name} backTo="/history" />
            <p class="body-l muted" style="margin:0 0 16px">
              {formatDate(w.started_at)} · {formatTime(w.started_at)} – {formatTime(w.ended_at)}
              {(w.paused_ms ?? 0) >= 60_000 && ` · paused ${formatDurationShort(w.paused_ms!)}`}
            </p>
            <div class="grid stats">
              <Stat label="Duration" value={formatDurationShort(workoutMs(w))} />
              {vol > 0 && <Stat label="Volume" value={formatCompact(fromKg(vol, unit))} unit={unitLabel(unit)} />}
              <Stat label="Sets" value={String(sets.length)} sub={`${groups.length} exercises`} />
              {prs > 0 && <div class="card tertiary stat"><div class="label-m">Records</div><div class="value num">{prs}</div></div>}
            </div>
            {w.notes && <div class="card high body-l" style="margin-top:12px;white-space:pre-wrap">{w.notes}</div>}
            <div class="grid two" style="margin-top:12px">
              {groups.map((g) => {
                const e = exercises.get(g.exerciseId);
                const note = g.sets.find((s) => s.exercise_note)?.exercise_note;
                const superset = g.sets[0].superset_id;
                const machine = g.sets[0].machine_id != null ? machines.get(g.sets[0].machine_id) : undefined;
                return (
                  <div class="card" key={g.index}>
                    <div class="row between" style="margin-bottom:8px">
                      <Link href={`/exercises/${g.exerciseId}`} class="title-m primary">{e?.name ?? 'Unknown exercise'}{machine && ` · ${machine.name}`}</Link>
                      {superset != null && <span class="badge">Superset</span>}
                    </div>
                    {note && <p class="body-m muted" style="margin:0 0 8px;white-space:pre-wrap">{note}</p>}
                    <SetRows sets={g.sets} tracking={e?.tracking ?? 'WEIGHT_REPS'} equipment={e?.equipment} />
                  </div>
                );
              })}
            </div>
          </>
        );
      }}
    </Async>
  );
}
