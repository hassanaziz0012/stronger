import { useState } from 'preact/hooks';
import type { Measurement } from '../api';
import { LineChart, smooth, trendChange } from '../charts';
import { clean, formatDate, formatMeasure, formatTime, MEASURES, measureToDisplay, measureUnit } from '../format';
import { Async, Section, Stat, TopBar, useApp, useLoad } from '../ui';

export function Body() {
  const { unit } = useApp();
  const l = useLoad<{ measurements: Measurement[] }>('/measurements');
  const [kind, setKind] = useState('WEIGHT');
  const [shown, setShown] = useState(30);

  return (
    <>
      <TopBar title="Body" />
      <Async l={l}>
        {({ measurements }) => {
          const kinds = MEASURES.filter((m) => measurements.some((x) => x.kind === m.kind));
          if (!kinds.length) return <div class="empty body-l">No measurements synced yet.</div>;
          const current = kinds.find((k) => k.kind === kind) ?? kinds[0];
          const rows = measurements.filter((m) => m.kind === current.kind); // newest first
          const points = [...rows].reverse().map((m) => ({ x: m.taken_at, y: measureToDisplay(m.kind, m.value, unit) }));
          const trend = current.kind === 'WEIGHT' ? smooth(points) : undefined;
          const series = trend ?? points;
          const u = measureUnit(current.kind, unit);
          const change = (days: number) => {
            const c = trendChange(series, days);
            return c == null ? '–' : `${c > 0 ? '+' : ''}${clean(c, 1)}`;
          };
          return (
            <>
              <div class="chips">
                {kinds.map((k) => (
                  <button key={k.kind} class={`chip ${k.kind === current.kind ? 'on' : ''}`} onClick={() => { setKind(k.kind); setShown(30); }}>{k.label}</button>
                ))}
              </div>
              <div class="grid stats">
                <div class="card primary stat">
                  <div class="label-m">{trend ? 'Trend' : 'Latest'}</div>
                  <div class="value num">{clean(series[series.length - 1].y, 1)}<small style="color:inherit;opacity:.8">{u}</small></div>
                  {trend && <div class="body-s">Smoothed, so daily swings don't mislead</div>}
                </div>
                <Stat label="7 days" value={change(7)} unit={u} />
                <Stat label="30 days" value={change(30)} unit={u} />
                <Stat label="90 days" value={change(90)} unit={u} />
              </div>
              <div class="card" style="margin-top:12px">
                <LineChart points={points} trend={trend} format={(y) => `${clean(y, 1)} ${u}`}
                  label={(p) => {
                    const t = trend?.find((x) => x.x === p.x);
                    return `${clean(p.y, 1)} ${u}${t ? ` (trend ${clean(t.y, 1)})` : ''} · ${formatDate(p.x)}`;
                  }} />
              </div>
              <Section title="Entries" action={<span class="body-m muted">{rows.length.toLocaleString()}</span>} />
              <div class="seg">
                {rows.slice(0, shown).map((m) => (
                  <div key={m.id}>
                    <div class="grow">
                      <div class="title-s num">{formatMeasure(m.kind, m.value, unit)}</div>
                      <div class="body-m muted">{formatDate(m.taken_at)} · {formatTime(m.taken_at)}{m.hc_id ? ' · From Health Connect' : ''}</div>
                    </div>
                  </div>
                ))}
              </div>
              {rows.length > shown && (
                <div class="row" style="justify-content:center;margin-top:24px">
                  <button class="btn tonal" onClick={() => setShown(shown + 60)}>Show more</button>
                </div>
              )}
            </>
          );
        }}
      </Async>
    </>
  );
}
