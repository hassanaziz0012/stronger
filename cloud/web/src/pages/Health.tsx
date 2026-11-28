import { useState } from 'preact/hooks';
import type { HealthDay, HealthSession } from '../api';
import { BarChart, LineChart } from '../charts';
import { fmt, formatDate, formatDurationShort, formatTime, plural, startOfWeek } from '../format';
import { Icon } from '../icons';
import { Async, ButtonGroup, Section, Stat, TopBar, useLoad } from '../ui';

type Range = '30' | '90' | '365';
const DAY = 86_400_000;

/** Local midnight of an ISO date, so days line up with the rest of the app. */
const dayStart = (iso: string) => { const [y, m, d] = iso.split('-').map(Number); return new Date(y, m - 1, d).getTime(); };

const avg = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null);

/** Daily bars for a month; weekly averages beyond that so bars stay readable. */
function bars(days: HealthDay[], value: (d: HealthDay) => number | null, range: Range, scale = 1) {
  const end = new Date(); end.setHours(0, 0, 0, 0);
  const n = Number(range);
  if (n <= 30) {
    const by = new Map(days.map((d) => [dayStart(d.date), value(d)]));
    return Array.from({ length: n }, (_, i) => {
      const t = end.getTime() - (n - 1 - i) * DAY;
      const v = by.get(t);
      return { label: fmt(t, { month: 'short', day: 'numeric' }), value: v == null ? 0 : Math.round((v / scale) * 10) / 10 };
    });
  }
  const weeks = new Map<number, number[]>();
  for (const d of days) {
    const v = value(d);
    if (v == null) continue;
    const w = startOfWeek(dayStart(d.date));
    weeks.set(w, [...(weeks.get(w) ?? []), v]);
  }
  const count = Math.ceil(n / 7);
  const last = startOfWeek(end.getTime());
  return Array.from({ length: count }, (_, i) => {
    const w = startOfWeek(last - (count - 1 - i) * 7 * DAY + DAY);
    const a = avg(weeks.get(w) ?? []);
    return { label: fmt(w, { month: 'short', day: 'numeric' }), value: a == null ? 0 : Math.round((a / scale) * 10) / 10 };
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
          const since = Date.now() - Number(range) * DAY;
          const days = all.filter((d) => dayStart(d.date) >= since - DAY);
          const steps = days.map((d) => d.steps).filter((x): x is number => x != null);
          const sleep = days.map((d) => d.sleep_minutes).filter((x): x is number => x != null);
          const heart = days.filter((d) => d.resting_heart_rate != null);
          const exercise = days.reduce((a, d) => a + (d.exercise_minutes ?? 0), 0);
          const per = range === '30' ? 'day' : 'day, weekly average';
          const avgSteps = avg(steps), avgSleep = avg(sleep), avgHeart = avg(heart.map((d) => d.resting_heart_rate!));
          const nights = days.filter((d) => d.sleep_start != null && d.sleep_end != null);
          const bed = avg(nights.map((d) => { const t = new Date(d.sleep_start!); let m = t.getHours() * 60 + t.getMinutes(); if (m < 12 * 60) m += 24 * 60; return m; }));
          const wake = avg(nights.map((d) => { const t = new Date(d.sleep_end!); return t.getHours() * 60 + t.getMinutes(); }));
          const clock = (m: number) => fmt(new Date(2000, 0, 1, Math.floor(m / 60) % 24, Math.round(m % 60)).getTime(), { hour: 'numeric', minute: '2-digit' });
          const recent = sessions.filter((s) => s.started_at >= since);

          return (
            <>
              <div class="row" style="margin-bottom:16px">
                <ButtonGroup options={[['30', '30 days'], ['90', '90 days'], ['365', '1 year']]} value={range} onChange={(r) => { setRange(r); setShown(20); }} />
              </div>
              <div class="grid stats">
                <div class="card primary stat">
                  <div class="label-m">Steps per day</div>
                  <div class="value num">{avgSteps == null ? '–' : Math.round(avgSteps).toLocaleString()}</div>
                  <div class="body-s">{steps.length ? `Average of ${plural(steps.length, 'day')}` : 'No steps shared'}</div>
                </div>
                <Stat label="Sleep per night" value={avgSleep == null ? '–' : formatDurationShort(avgSleep * 60_000)} sub={bed != null && wake != null ? `${clock(bed)} – ${clock(wake)}` : undefined} />
                <Stat label="Resting heart rate" value={avgHeart == null ? '–' : String(Math.round(avgHeart))} unit={avgHeart == null ? undefined : 'bpm'} />
                <Stat label="Other workouts" value={formatDurationShort(exercise * 60_000)} sub={plural(recent.length, 'session')} />
              </div>

              <div class="grid two" style="margin-top:12px">
                {steps.length > 0 && (
                  <Card title="Steps" sub={`Per ${per}`}>
                    <BarChart labelEvery={range === '30' ? 7 : 4} bars={bars(days, (d) => d.steps, range)} />
                  </Card>
                )}
                {sleep.length > 0 && (
                  <Card title="Sleep" sub={`Hours per ${range === '30' ? 'night' : 'night, weekly average'}`}>
                    <BarChart labelEvery={range === '30' ? 7 : 4} goal={7} bars={bars(days, (d) => d.sleep_minutes, range, 60)} />
                  </Card>
                )}
              </div>

              {heart.length > 0 && (
                <>
                  <Section title="Resting heart rate" />
                  <div class="card">
                    <LineChart points={heart.map((d) => ({ x: dayStart(d.date), y: d.resting_heart_rate! }))} format={(y) => `${Math.round(y)} bpm`}
                      label={(p) => `${Math.round(p.y)} bpm · ${formatDate(p.x)}`} />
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
                          <div class="body-m muted">{formatDate(s.started_at)} · {formatTime(s.started_at)}{s.title !== s.type_label ? ` · ${s.type_label}` : ''}</div>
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
