import { createContext, type ComponentChildren } from 'preact';
import { useContext, useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { cached, load, Unauthorized, type Exercise, type Machine, type Meta } from './api';
import type { Unit } from './format';
import { Icon } from './icons';

// ---- Routing: history API, no library ----

export function navigate(to: string, replace = false) {
  // Pages reached from inside the app carry inApp, so Back knows it can just go back.
  if (replace) history.replaceState(history.state, '', to);
  else history.pushState({ inApp: true }, '', to);
  dispatchEvent(new PopStateEvent('popstate'));
  window.scrollTo(0, 0);
}

export function usePath(): string {
  const [path, setPath] = useState(location.pathname);
  useEffect(() => {
    const on = () => setPath(location.pathname);
    addEventListener('popstate', on);
    return () => removeEventListener('popstate', on);
  }, []);
  return path;
}

export function Link({ href, class: cls, children, ...rest }: { href: string; class?: string; children: ComponentChildren; [k: string]: unknown }) {
  return (
    <a href={href} class={cls} {...rest} onClick={(e) => {
      if (e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
      e.preventDefault();
      navigate(href);
    }}>{children}</a>
  );
}

export function back(fallback: string) {
  if (history.state?.inApp) history.back();
  else navigate(fallback, true);
}

// ---- App-wide state ----

export interface AppState {
  unit: Unit;
  setUnit: (u: Unit) => void;
  meta: Meta;
  exercises: Map<number, Exercise>;
  machines: Map<number, Machine>;
  signOut: () => void;
  openSettings: () => void;
}

export const App = createContext<AppState>(null as unknown as AppState);
export const useApp = () => useContext(App);

// ---- Data loading ----

export type Loaded<T> = { data?: T; error?: string; loading: boolean; reload: () => void };

/** Shows the cached copy at once (if any) and refreshes it; signs out on a rejected token. */
export function useLoad<T>(path: string | null): Loaded<T> {
  const { signOut } = useApp();
  const [state, setState] = useState<{ data?: T; error?: string; loading: boolean }>(() => ({ data: path ? cached<T>(path) : undefined, loading: !!path }));
  const [n, setN] = useState(0);
  useEffect(() => {
    if (!path) return;
    let live = true;
    setState((s) => ({ data: cached<T>(path) ?? s.data, loading: true }));
    load<T>(path).then(
      (data) => live && setState({ data, loading: false }),
      (e) => {
        if (e instanceof Unauthorized) signOut();
        else if (live) setState((s) => ({ ...s, error: e.message, loading: false }));
      },
    );
    return () => { live = false; };
  }, [path, n]);
  return { ...state, reload: () => setN((x) => x + 1) };
}

// ---- Pieces ----

export function Loader() {
  return <div class="loader" role="progressbar" aria-label="Loading"><span /></div>;
}

export function ErrorCard({ message, retry }: { message: string; retry?: () => void }) {
  return (
    <div class="error-card row between">
      <span class="body-m">{message}</span>
      {retry && <button class="btn text" style="color:inherit" onClick={retry}>Retry</button>}
    </div>
  );
}

/** Renders loading, error and data states of [l] in one place. */
export function Async<T>({ l, children }: { l: Loaded<T>; children: (data: T) => ComponentChildren }) {
  if (l.data !== undefined) return <>{children(l.data)}</>;
  if (l.error) return <ErrorCard message={l.error} retry={l.reload} />;
  return <Loader />;
}

export function TopBar({ title, backTo, actions }: { title?: string; backTo?: string; actions?: ComponentChildren }) {
  const { openSettings } = useApp();
  return (
    <header class="top-bar">
      {backTo && <button class="icon-btn" aria-label="Back" onClick={() => back(backTo)}><Icon name="back" /></button>}
      <div class="title title-l">{title}</div>
      {actions}
      {/* The rail holds settings on wide screens; phones get it here. */}
      {!backTo && <button class="icon-btn compact-only" aria-label="Settings" onClick={openSettings}><Icon name="settings" /></button>}
    </header>
  );
}

export function Section({ title, action }: { title: string; action?: ComponentChildren }) {
  return <div class="section"><h2 class="title-m" style="margin:0">{title}</h2>{action}</div>;
}

export function Stat({ label, value, unit, sub }: { label: string; value: string; unit?: string; sub?: string }) {
  return (
    <div class="card stat">
      <div class="label-m muted">{label}</div>
      <div class="value num">{value}{unit && <small>{unit}</small>}</div>
      {sub && <div class="body-s muted">{sub}</div>}
    </div>
  );
}

export function ButtonGroup<T extends string>({ options, value, onChange, small }: { options: [T, string][]; value: T; onChange: (v: T) => void; small?: boolean }) {
  return (
    <div class={`button-group ${small ? 'small' : ''}`} role="radiogroup">
      {options.map(([v, label]) => (
        <button key={v} role="radio" aria-checked={v === value} class={v === value ? 'on' : ''} onClick={() => onChange(v)}>{label}</button>
      ))}
    </div>
  );
}

/**
 * Masonry: as many columns as fit at [minWidth], each item going to the shortest column so far
 * (by [weight], a rough height estimate). Keeps the left-to-right, top-to-bottom reading order.
 */
export function Masonry<T>({ items, weight, render, minWidth = 320, gap = 12 }: {
  items: T[]; weight: (item: T) => number; render: (item: T) => ComponentChildren; minWidth?: number; gap?: number;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const [cols, setCols] = useState(1);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const fit = () => setCols(Math.max(1, Math.floor((el.clientWidth + gap) / (minWidth + gap))));
    fit();
    const ro = new ResizeObserver(fit);
    ro.observe(el);
    return () => ro.disconnect();
  }, [minWidth, gap]);
  const columns: T[][] = Array.from({ length: cols }, () => []);
  const heights = new Array(cols).fill(0);
  for (const item of items) {
    const i = heights.indexOf(Math.min(...heights));
    columns[i].push(item);
    heights[i] += weight(item);
  }
  return (
    <div ref={ref} class="masonry" style={`gap:${gap}px`}>
      {columns.map((c, i) => <div key={i} class="stack" style={`gap:${gap}px`}>{c.map(render)}</div>)}
    </div>
  );
}
