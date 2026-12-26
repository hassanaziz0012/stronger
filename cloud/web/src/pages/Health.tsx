import { useState } from 'preact/hooks';
import type { HealthDay, HealthSession } from '../api';
import { BarChart, LineChart } from '../charts';
import { dayOf, fmt, fmtDay, formatDurationShort, formatTime, minutesOfDay, plural, weekOf } from '../format';
import { Icon } from '../icons';
import { healthWindow, isoDay } from '../stats';
import { Async, ButtonGroup, Section, Stat, TopBar, useLoad } from '../ui';

type Range = '30' | '90' | '365';
const DAY = 86_400_000;

// Health days are dates in the phone's time zone, handled as days since 1970-01-01 (see dayOf).

/** Monday-start weeks, like the app's health chart whatever the first day of the week. */
const monday = (day: number) => weekOf(day, 1);

const avg = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null);

/** Daily bars for a month; weekly averages beyond that so bars stay readable. */
function bars(points: { day: number; value: number }[], range: Range, endDay: number, scale = 1) {
  const n = Number(range);
  const label = (day: number) => fmtDay(day, { month: 'short', day: 'numeric' });
  const round = (v: number | null | undefined) => (v == null ? 0 : Math.round((v / scale) * 10) / 10);
  if (n <= 30) {
    const by = new Map(points.map((p) => [p.day, p.value]));
    return Array.from({ length: n }, (_, i) => {
      const day = endDay - (n - 1 - i);
      return { label: label(day), value: round(by.get(day)) };
    });
  }
  const weeks = new Map<number, number[]>();
  for (const p of points) weeks.set(monday(p.day), [...(weeks.get(monday(p.day)) ?? []), p.value]);
  const count = Math.ceil(n / 7);
  return Array.from({ length: count }, (_, i) => {
    const w = monday(endDay) - (count - 1 - i) * 7;
    return { label: label(w), value: round(avg(weeks.get(w) ?? [])) };
  });
}

function Card({ title, sub, children }: { title: string; sub?: string; children: preact.ComponentChildren }) {
  return (
    <div class="card">
      <div class="row between"><span class="title-m">{title}</span>{sub && <span class="body-s muted">{sub}</span>}</div>
      <div style="margin-top:12px">{children}</div>
    </div>
  );
}

export function Health() {
  const l = useLoad<{ days: HealthDay[]; sessions: HealthSession[] }>('/health');
  const [range, setRange] = useState<Range>('30');
  const [shown, setShown] = useState(20);

  return (
    <>
      <TopBar title="Health" />
      <Async l={l}>
        {({ days: all, sessions }) => {
          if (!all.length && !sessions.length) {
            return <div class="empty body-l">No Health Connect data synced yet. On your phone, connect Health Connect in Stronger's Settings and allow steps, sleep and heart rate.</div>;
          }
          const today = dayOf(Date.now());
          const span = Number(range);
          const since = today - (span - 1);
          const days = all.filter((d) => isoDay(d.date) >= since);
          // Steps are still growing today, so they stop at yesterday (as in the app).
          const steps = healthWindow(all, (d) => d.steps, today, span, true);
          const sleep = healthWindow(all, (d) => d.sleep_minutes, today, span);
          const heart = healthWindow(all, (d) => d.resting_heart_rate, today, span);
          const exercise = days.reduce((a, d) => a + (d.exercise_minutes ?? 0), 0);
          const per = range === '30' ? 'day' : 'day, weekly average';
          const avgSteps = avg(steps.map((p) => p.value)), avgSleep = avg(sleep.map((p) => p.value)), avgHeart = avg(heart.map((p) => p.value));
          const nights = days.filter((d) => d.sleep_start != null && d.sleep_end != null);
          const bed = avg(nights.map((d) => { let m = minutesOfDay(d.sleep_start!); if (m < 12 * 60) m += 24 * 60; return m; }));
          const wake = avg(nights.map((d) => { return minutesOfDay(d.sleep_end!); }));
          const clock = (m: number) => fmt(Date.UTC(2000, 0, 1, Math.floor(m / 60) % 24, Math.round(m % 60)), { hour: 'numeric', minute: '2-digit', timeZone: 'UTC' });
          const recent = sessions.filter((s) => dayOf(s.started_at) >= since);

          return (
            <>
              <div class="row" style="margin-bottom:16px">
                <ButtonGroup options={[['30', '30 days'], ['90', '90 days'], ['365', '1 year']]} value={range} onChange={(r) => { setRange(r); setShown(20); }} />
              </div>
              <div class="grid stats">
                <div class="card primary stat">
                  <div class="label-m">Steps per day</div>
                  <div class="value num">{avgSteps == null ? '–' : Math.round(avgSteps).toLocaleString()}</div>
                  <div class="body-s">{steps.length ? `Average of ${plural(steps.length, 'day')}, not counting today` : 'No steps shared'}</div>
                </div>
                <Stat label="Sleep per night" value={avgSleep == null ? '–' : formatDurationShort(avgSleep * 60_000)} sub={bed != null && wake != null ? `${clock(bed)} – ${clock(wake)}` : undefined} />
                <Stat label="Resting heart rate" value={avgHeart == null ? '–' : String(Math.round(avgHeart))} unit={avgHeart == null ? undefined : 'bpm'} />
                <Stat label="Other workouts" value={formatDurationShort(exercise * 60_000)} sub={plural(recent.length, 'session')} />
              </div>

              <div class="grid two" style="margin-top:12px">
                {steps.length > 0 && (
                  <Card title="Steps" sub={`Per ${per}`}>
                    <BarChart labelEvery={range === '30' ? 7 : 4} bars={bars(steps, range, today - 1)} />
                  </Card>
                )}
                {sleep.length > 0 && (
                  <Card title="Sleep" sub={`Hours per ${range === '30' ? 'night' : 'night, weekly average'}`}>
                    <BarChart labelEvery={range === '30' ? 7 : 4} goal={7} bars={bars(sleep, range, today, 60)} />
                  </Card>
                )}
              </div>

              {heart.length > 0 && (
                <>
                  <Section title="Resting heart rate" />
                  <div class="card">
                    <LineChart timeZone="UTC" points={heart.map((p) => ({ x: p.day * DAY, y: p.value }))} format={(y) => `${Math.round(y)} bpm`}
                      label={(p) => `${Math.round(p.y)} bpm · ${fmtDay(p.x / DAY, { weekday: 'short', month: 'short', day: 'numeric' })}`} />
                  </div>
                </>
              )}

              {recent.length > 0 && (
                <>
                  <Section title="Workouts from other apps" action={<span class="body-m muted">{recent.length.toLocaleString()}</span>} />
                  <div class="seg">
                    {recent.slice(0, shown).map((s) => (
                      <div key={s.id}>
                        <span class="lead"><Icon name="run" size={20} /></span>
                        <div class="grow">
                          <div class="title-s">{s.title}</div>
                          <div class="body-m muted">{fmt(s.started_at, { weekday: 'short', month: 'short', day: 'numeric' })} · {formatTime(s.started_at)}{s.title !== s.type_label ? ` · ${s.type_label}` : ''}</div>
                        </div>
                        <span class="title-s num">{formatDurationShort(s.ended_at - s.started_at)}</span>
                      </div>
                    ))}
                  </div>
                  {recent.length > shown && (
                    <div class="row" style="justify-content:center;margin-top:24px">
                      <button class="btn tonal" onClick={() => setShown(shown + 40)}>Show more</button>
                    </div>
                  )}
                </>
              )}
            </>
          );
        }}
      </Async>
    </>
  );
}
