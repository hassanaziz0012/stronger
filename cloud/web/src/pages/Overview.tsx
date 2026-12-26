import type { Overview as OverviewData, Workout, WorkoutSet } from '../api';
import { BarChart, LineChart, smooth, trendChange } from '../charts';
import { clean, fmt, formatCompact, formatDate, formatMeasure, fromKg, prLabels, dayOf, firstDayOfWeek, fmtDay, weekOf, unitLabel, formatSet, relativeDay } from '../format';
import { Icon } from '../icons';
import { weekStreak } from '../stats';
import { Async, Link, Section, Stat, TopBar, useApp, useLoad } from '../ui';
import { setsByWorkout, WorkoutCard } from './shared';

const DAY = 86_400_000;

function Heatmap({ starts, first }: { starts: number[]; first: number }) {
  const days = new Set(starts.map(dayOf));
  const today = dayOf(Date.now());
  const cells = [];
  for (let d = weekOf(today, first) - 25 * 7; d <= weekOf(today, first) + 6; d++) {
    cells.push(<i key={d} class={d > today ? 'out' : days.has(d) ? 'on' : ''} title={fmtDay(d, { weekday: 'short', month: 'short', day: 'numeric' })} />);
  }
  return <div class="heat">{cells}</div>;
}

export function Overview() {
  const { unit, meta, exercises } = useApp();
  const o = useLoad<OverviewData>('/overview');
  const recent = useLoad<{ workouts: Workout[]; sets: WorkoutSet[] }>('/workouts?limit=4');

  return (
    <>
      <TopBar title="Overview" />
      <Async l={o}>
        {(d) => {
          const goal = Number(meta.weekly_goal ?? d.meta.weekly_goal ?? 3);
          const first = firstDayOfWeek(meta.first_day_of_week ?? d.meta.first_day_of_week);
          const starts = d.starts.map(dayOf);
          const counts = new Map<number, number>();
          for (const s of starts) counts.set(weekOf(s, first), (counts.get(weekOf(s, first)) ?? 0) + 1);
          const week = weekOf(dayOf(Date.now()), first);
          const thisWeek = counts.get(week) ?? 0;
          const weeks = Array.from({ length: 16 }, (_, i) => week - (15 - i) * 7);
          const weight = d.weight.map((w) => ({ x: w.taken_at, y: fromKg(w.value, unit) }));
          const trend = smooth(weight);
          const change30 = trendChange(trend, 30);
          const hours = d.totals.duration_ms / 3_600_000;
          return (
            <>
              <div class="grid stats">
                <div class="card primary stat">
                  <div class="label-m">This week</div>
                  <div class="value num">{thisWeek}<small style="color:inherit;opacity:.8">/ {goal}</small></div>
                  <div class="body-s">{thisWeek >= goal ? 'Goal met' : `${goal - thisWeek} to go`}</div>
                </div>
                <Stat label="Week streak" value={String(weekStreak(starts, dayOf(Date.now()), first))} unit="weeks" />
                <Stat label="Workouts" value={d.totals.workouts.toLocaleString()} sub={d.totals.first_at ? `Since ${fmt(d.totals.first_at, { month: 'short', year: 'numeric' })}` : undefined} />
                <Stat label="Time trained" value={clean(hours, hours < 10 ? 1 : 0)} unit="h" />
                <Stat label="Volume lifted" value={formatCompact(fromKg(d.totals.volume_kg, unit))} unit={unitLabel(unit)} sub={`${d.totals.sets.toLocaleString()} sets`} />
              </div>

              <div class="grid two" style="margin-top:12px">
                <div class="card">
                  <div class="row between"><span class="title-m">Workouts per week</span><span class="body-s muted">Goal {goal}</span></div>
                  <div style="margin-top:12px">
                    <BarChart goal={goal} labelEvery={3} bars={weeks.map((w) => ({ label: fmtDay(w, { month: 'short', day: 'numeric' }), value: counts.get(w) ?? 0, dim: (counts.get(w) ?? 0) < goal }))} />
                  </div>
                </div>
                <div class="card">
                  <div class="title-m" style="margin-bottom:12px">Last 26 weeks</div>
                  <Heatmap starts={d.starts} first={first} />
                </div>
              </div>

              {weight.length > 0 && (
                <>
                  <Section title="Body weight" action={<Link class="btn text" href="/body">See all</Link>} />
                  <div class="card">
                    <div class="row wrap" style="gap:32px;margin-bottom:8px">
                      <div><div class="label-m muted">Trend</div><div class="headline-s num">{clean(trend[trend.length - 1].y, 1)} <span class="body-m muted">{unitLabel(unit)}</span></div></div>
                      {change30 != null && <div><div class="label-m muted">30 days</div><div class="headline-s num">{change30 > 0 ? '+' : ''}{clean(change30, 1)}</div></div>}
                      <div><div class="label-m muted">Last weighed</div><div class="title-m" style="margin-top:6px">{formatMeasure('WEIGHT', d.weight[d.weight.length - 1].value, unit)} · {relativeDay(d.weight[d.weight.length - 1].taken_at)}</div></div>
                    </div>
                    <LineChart points={weight.filter((p) => p.x > Date.now() - 180 * DAY)} trend={trend.filter((p) => p.x > Date.now() - 180 * DAY)} format={(y) => `${clean(y, 1)} ${unitLabel(unit)}`} />
                  </div>
                </>
              )}

              {d.records.length > 0 && (
                <>
                  <Section title="Recent records" />
                  <div class="seg">
                    {d.records.map((s) => {
                      const e = exercises.get(s.exercise_id);
                      return (
                        <Link key={s.id} href={`/exercises/${s.exercise_id}`}>
                          <span class="lead" style="background:var(--md-sys-color-tertiary-container);color:var(--md-sys-color-on-tertiary-container)"><Icon name="trophy" size={20} filled /></span>
                          <div class="grow">
                            <div class="title-s">{e?.name ?? 'Exercise'}</div>
                            <div class="body-m muted">{prLabels(s.pr_mask).join(', ')} · {formatDate(s.started_at)}</div>
                          </div>
                          <span class="title-s num">{e ? formatSet(s, e.tracking, unit, e.equipment) : ''}</span>
                        </Link>
                      );
                    })}
                  </div>
                </>
              )}
            </>
          );
        }}
      </Async>

      <Section title="Recent workouts" action={<Link class="btn text" href="/history">History</Link>} />
      <Async l={recent}>
        {(r) => {
          const by = setsByWorkout(r.sets);
          return r.workouts.length
            ? <div class="grid two">{r.workouts.map((w) => <WorkoutCard key={w.id} workout={w} sets={by.get(w.id) ?? []} />)}</div>
            : <div class="empty body-l">No workouts synced yet. Open Stronger on your phone and turn on cloud sync in Settings.</div>;
        }}
      </Async>
    </>
  );
}
