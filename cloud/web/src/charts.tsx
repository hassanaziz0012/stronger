import { useLayoutEffect, useRef, useState } from 'preact/hooks';
import { fmt } from './format';

export interface Point { x: number; y: number }

const H = 220, PAD = { l: 44, r: 12, t: 12, b: 28 };

/** Charts draw at their real pixel width, so text stays its true size and heights stay put on any screen. */
function useWidth(): [preact.RefObject<HTMLDivElement>, number] {
  const ref = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(640);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(([e]) => setW(Math.max(240, Math.round(e.contentRect.width))));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  return [ref, w];
}

function niceTicks(min: number, max: number, count = 4): number[] {
  if (min === max) { min -= 1; max += 1; }
  const raw = (max - min) / count;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= raw) ?? raw;
  const out: number[] = [];
  for (let v = Math.floor(min / step) * step; v <= max + step * 0.001; v += step) out.push(Math.round(v * 1e6) / 1e6);
  return out;
}

const shortNum = (v: number) => (Math.abs(v) >= 10_000 ? `${Math.round(v / 1000)}k` : Math.abs(v) >= 1000 ? `${(v / 1000).toFixed(1)}k` : String(Math.round(v * 10) / 10));

/** Values over time, with an optional smoothed trend drawn over them. Hover or tap to read a point. */
export function LineChart({ points, trend, format, label, timeZone }: {
  points: Point[];
  trend?: Point[];
  format: (y: number) => string;
  label?: (p: Point) => string;
  /** 'UTC' when x are plain dates rather than instants. */
  timeZone?: string;
}) {
  const [hover, setHover] = useState<number | null>(null);
  const [ref, W] = useWidth();
  // Keeps the measured wrapper, so a chart first drawn empty still learns its width.
  if (points.length === 0) return <div ref={ref}><div class="empty body-m">Nothing to chart yet.</div></div>;

  const xs = points.map((p) => p.x), ys = [...points, ...(trend ?? [])].map((p) => p.y);
  let x0 = Math.min(...xs), x1 = Math.max(...xs);
  if (x0 === x1) { x0 -= 86_400_000; x1 += 86_400_000; }
  const ticks = niceTicks(Math.min(...ys), Math.max(...ys));
  const y0 = ticks[0], y1 = ticks[ticks.length - 1];
  const sx = (x: number) => PAD.l + ((x - x0) / (x1 - x0)) * (W - PAD.l - PAD.r);
  const sy = (y: number) => H - PAD.b - ((y - y0) / (y1 - y0 || 1)) * (H - PAD.t - PAD.b);
  const path = (ps: Point[]) => ps.map((p, i) => `${i ? 'L' : 'M'}${sx(p.x).toFixed(1)},${sy(p.y).toFixed(1)}`).join('');
  const line = path(points);
  const area = `${line}L${sx(points[points.length - 1].x)},${H - PAD.b}L${sx(points[0].x)},${H - PAD.b}Z`;

  const span = x1 - x0;
  const xFmt: Intl.DateTimeFormatOptions = span > 400 * 86_400_000 ? { month: 'short', year: '2-digit' } : { month: 'short', day: 'numeric' };
  if (timeZone) xFmt.timeZone = timeZone;
  const nx = W < 480 ? 3 : 4;
  const xTicks = Array.from({ length: nx }, (_, i) => x0 + (span * i) / (nx - 1));

  const onMove = (e: PointerEvent) => {
    const svg = e.currentTarget as SVGSVGElement;
    const r = svg.getBoundingClientRect();
    const x = ((e.clientX - r.left) / r.width) * W;
    let best = 0;
    points.forEach((p, i) => { if (Math.abs(sx(p.x) - x) < Math.abs(sx(points[best].x) - x)) best = i; });
    setHover(best);
  };

  const hp = hover != null ? points[hover] : points[points.length - 1];
  return (
    <div ref={ref}>
      <svg class="chart" width={W} height={H} viewBox={`0 0 ${W} ${H}`} onPointerMove={onMove} onPointerLeave={() => setHover(null)} role="img">
        {ticks.map((t) => (
          <g key={t}>
            <line class="grid-line" x1={PAD.l} x2={W - PAD.r} y1={sy(t)} y2={sy(t)} />
            <text class="axis" x={PAD.l - 8} y={sy(t) + 4} text-anchor="end">{shortNum(t)}</text>
          </g>
        ))}
        {xTicks.map((t, i) => (
          <text key={i} class="axis" x={sx(t)} y={H - 8} text-anchor={i === 0 ? 'start' : i === nx - 1 ? 'end' : 'middle'}>{fmt(t, xFmt)}</text>
        ))}
        <path class="area" d={area} />
        <path class="line" d={line} style={trend ? 'opacity:.45;stroke-width:2' : ''} />
        {trend && <path class="trend" d={path(trend)} />}
        {points.length <= 40 && points.map((p, i) => <circle key={i} class="dot" cx={sx(p.x)} cy={sy(p.y)} r={hover === i ? 6 : 3.5} />)}
        {hover != null && (
          <>
            <line class="hover-line" x1={sx(hp.x)} x2={sx(hp.x)} y1={PAD.t} y2={H - PAD.b} />
            <circle class="dot" cx={sx(hp.x)} cy={sy(hp.y)} r={6} />
          </>
        )}
      </svg>
      <div class="chart-tip">{label ? label(hp) : `${format(hp.y)} · ${fmt(hp.x, { month: 'short', day: 'numeric', year: 'numeric' })}`}</div>
    </div>
  );
}

/** One bar per bucket, an optional goal line across. */
export function BarChart({ bars, goal, labelEvery = 1 }: { bars: { label: string; value: number; dim?: boolean }[]; goal?: number; labelEvery?: number }) {
  const [ref, W] = useWidth();
  const max = Math.max(goal ?? 0, ...bars.map((b) => b.value), 1);
  const h = 160, bottom = 22, top = 8;
  // Fewer labels when bars are narrow.
  const every = Math.max(labelEvery, Math.ceil(56 / (W / bars.length)));
  const bw = W / bars.length;
  const sy = (v: number) => h - bottom - (v / max) * (h - bottom - top);
  return (
    <div ref={ref}>
    <svg class="chart" width={W} height={h} viewBox={`0 0 ${W} ${h}`} role="img">
      {bars.map((b, i) => {
        const y = sy(b.value);
        const height = Math.max(h - bottom - y, b.value > 0 ? 4 : 0);
        return (
          <g key={i}>
            <rect class={`bar ${b.dim ? 'dim' : ''}`} x={i * bw + bw * 0.18} y={h - bottom - height} width={bw * 0.64} height={height} rx={Math.min(8, bw * 0.32)}>
              <title>{`${b.label}: ${b.value}`}</title>
            </rect>
            {i % every === 0 && <text class="axis" x={i * bw + bw / 2} y={h - 6} text-anchor="middle">{b.label}</text>}
          </g>
        );
      })}
      {goal != null && <line class="goal" x1={0} x2={W} y1={sy(goal)} y2={sy(goal)} />}
    </svg>
    </div>
  );
}

/** The app's body-weight trend (Insights.smoothedTrend): time-aware smoothing, ~10-day half-life. Oldest first. */
export function smooth(points: Point[], halfLifeDays = 10): Point[] {
  if (!points.length) return [];
  let trend = points[0].y, last = points[0].x;
  return points.map((p) => {
    const days = Math.max(0, p.x - last) / 86_400_000;
    const keep = Math.exp((-days * Math.LN2) / halfLifeDays);
    trend = trend * keep + p.y * (1 - keep);
    last = p.x;
    return { x: p.x, y: trend };
  });
}

/** Change in the trend over the last [days], or null without data that far back or since. */
export function trendChange(trend: Point[], days: number, now = Date.now()): number | null {
  if (trend.length < 2 || trend[trend.length - 1].x <= now - days * 86_400_000) return null;
  const start = [...trend].reverse().find((p) => p.x <= now - days * 86_400_000);
  return start ? trend[trend.length - 1].y - start.y : null;
}
