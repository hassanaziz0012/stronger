import { render } from 'preact';
import { useEffect, useMemo, useRef, useState } from 'preact/hooks';
import { api, clearCache, getToken, setToken, Unauthorized, type Exercise, type Machine, type Meta } from './api';
import { formatDate, formatTime, relativeDay, setZone, type Unit } from './format';
import { Icon, type IconName } from './icons';
import { applyTheme, DEFAULT_SEED } from './theme';
import { App, ButtonGroup, ErrorCard, Link, Loader, navigate, usePath, type AppState } from './ui';
import { Overview } from './pages/Overview';
import { History } from './pages/History';
import { WorkoutPage } from './pages/Workout';
import { Exercises } from './pages/Exercises';
import { ExercisePage } from './pages/Exercise';
import { Body } from './pages/Body';
import { Health } from './pages/Health';
import { Templates } from './pages/Templates';
import './style.css';

applyTheme(localStorage.getItem('seed') ?? DEFAULT_SEED);

const TABS: { href: string; label: string; icon: IconName; match: (p: string) => boolean }[] = [
  { href: '/', label: 'Overview', icon: 'home', match: (p) => p === '/' },
  { href: '/history', label: 'History', icon: 'calendar', match: (p) => p.startsWith('/history') || p.startsWith('/workouts') },
  { href: '/exercises', label: 'Exercises', icon: 'fitness', match: (p) => p.startsWith('/exercises') },
  { href: '/body', label: 'Body', icon: 'body', match: (p) => p.startsWith('/body') },
  { href: '/health', label: 'Health', icon: 'health', match: (p) => p.startsWith('/health') },
  { href: '/templates', label: 'Templates', icon: 'templates', match: (p) => p.startsWith('/templates') },
];

/** Why a token the server accepted is still no good here: the website only ever reads. */
function refusal(scope?: string): string | null {
  if (scope === 'read') return null;
  const which = scope === 'write' ? "That is the phone's write token" : scope === 'edit' ? 'That token can change your data (the edit token)' : "That isn't a read-only token";
  return `${which}. Use the read-only token here.`;
}

function Login({ onToken, notice }: { onToken: (t: string) => void; notice: string | null }) {
  const [value, setValue] = useState('');
  const [error, setError] = useState<string | null>(notice);
  const [busy, setBusy] = useState(false);
  const submit = async (e: Event) => {
    e.preventDefault();
    const t = value.trim();
    if (!t) return;
    setBusy(true); setError(null);
    try {
      const ping = await api<{ scope?: string }>('/ping', t);
      const no = refusal(ping.scope);
      if (no) { setError(no); return; }
      onToken(t);
    } catch (err) {
      setError(err instanceof Unauthorized ? 'That token was not accepted.' : (err as Error).message);
    } finally { setBusy(false); }
  };
  return (
    <div class="login">
      <form class="card stack" onSubmit={submit}>
        <div class="primary"><Icon name="fitness" size={40} filled /></div>
        <h1 class="headline-m" style="margin:0">Stronger</h1>
        <p class="body-l muted" style="margin:0">Your workouts and body measurements, synced from your phone. Enter your access token to continue.</p>
        <label class="field">
          <Icon name="settings" />
          <input type="password" placeholder="Access token" autocomplete="current-password" value={value} onInput={(e) => setValue((e.target as HTMLInputElement).value)} autofocus />
        </label>
        {error && <ErrorCard message={error} />}
        <div class="row" style="justify-content:flex-end">
          <button class="btn filled large" disabled={busy || !value.trim()}>{busy ? 'Checking…' : 'Sign in'}</button>
        </div>
      </form>
    </div>
  );
}

function SettingsDialog({ open, onClose, state }: { open: boolean; onClose: () => void; state: AppState }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => { if (open) ref.current?.showModal(); else ref.current?.close(); }, [open]);
  const synced = state.meta.last_sync_at ? Number(state.meta.last_sync_at) : null;
  return (
    <dialog ref={ref} onClose={onClose} onClick={(e) => { if (e.target === ref.current) onClose(); }}>
      <div class="stack">
        <h2 class="headline-s" style="margin:0 0 8px">Settings</h2>
        <div class="row between">
          <span class="body-l">Weight unit</span>
          <ButtonGroup options={[['KG', 'kg'], ['LB', 'lbs']]} value={state.unit} onChange={state.setUnit} />
        </div>
        <div class="body-m muted">
          {synced ? `Last synced from your phone ${relativeDay(synced).toLowerCase()}, ${formatDate(synced)} at ${formatTime(synced)}.` : 'Nothing has synced from your phone yet.'}
        </div>
        <div class="row between" style="margin-top:8px">
          <button class="btn text" onClick={state.signOut}><Icon name="logout" size={18} />Sign out</button>
          <button class="btn tonal" onClick={onClose}>Done</button>
        </div>
      </div>
    </dialog>
  );
}

function Shell({ token, onSignOut }: { token: string; onSignOut: (why?: string) => void }) {
  const path = usePath();
  const [meta, setMeta] = useState<Meta | null>(null);
  const [exercises, setExercises] = useState<Map<number, Exercise> | null>(null);
  const [machines, setMachines] = useState<Map<number, Machine>>(new Map());
  const [error, setError] = useState<string | null>(null);
  const [unit, setUnitState] = useState<Unit | null>(() => localStorage.getItem('unit') as Unit | null);
  const [settings, setSettings] = useState(false);

  useEffect(() => {
    let loaded = false;
    const refresh = () => Promise.all([api<{ meta: Meta }>('/meta', token), api<{ exercises: Exercise[]; machines: Machine[] }>('/exercises', token)]).then(
      ([m, e]) => {
        loaded = true;
        setZone(m.meta.timezone);
        setMeta(m.meta);
        if (m.meta.seed_color) applyTheme(m.meta.seed_color);
        setExercises(new Map(e.exercises.map((x) => [x.id, x])));
        setMachines(new Map(e.machines.map((x) => [x.id, x])));
      },
      // With the app on screen, a failed refresh stays quiet.
      (e) => (e instanceof Unauthorized ? onSignOut() : loaded || setError(e.message)),
    );
    // A token saved before only read-only ones were accepted is signed out.
    api<{ scope?: string }>('/ping', token).then((p) => { const no = refusal(p.scope); if (no) onSignOut(no); }, () => {});
    refresh();
    // Coming back to the tab picks up what the phone synced meanwhile.
    addEventListener('focus', refresh);
    return () => removeEventListener('focus', refresh);
  }, [token]);

  const state = useMemo<AppState | null>(() => meta && exercises && {
    unit: unit ?? ((meta.unit as Unit) || 'KG'),
    setUnit: (u) => { localStorage.setItem('unit', u); setUnitState(u); },
    meta,
    exercises,
    machines,
    signOut: () => onSignOut(),
    openSettings: () => setSettings(true),
  }, [meta, exercises, machines, unit]);

  let page;
  let m: RegExpMatchArray | null;
  if (!state) page = error ? <div style="padding-top:24px"><ErrorCard message={error} retry={() => location.reload()} /></div> : <Loader />;
  else if (path === '/') page = <Overview />;
  else if (path === '/history') page = <History />;
  else if ((m = path.match(/^\/workouts\/(-?\d+)$/))) page = <WorkoutPage id={Number(m[1])} />;
  else if (path === '/exercises') page = <Exercises />;
  else if ((m = path.match(/^\/exercises\/(-?\d+)$/))) page = <ExercisePage id={Number(m[1])} />;
  else if (path === '/body') page = <Body />;
  else if (path === '/health') page = <Health />;
  else if (path === '/templates') page = <Templates />;
  else page = <div class="empty"><p class="title-l">Nothing here.</p><Link class="btn tonal" href="/">Go to overview</Link></div>;

  const nav = (cls: string) => TABS.map((t) => {
    const active = t.match(path);
    return (
      <Link key={t.href} href={t.href} class={`nav-item ${active ? 'active' : ''} ${cls}`} aria-current={active ? 'page' : undefined}>
        <span class="pill"><Icon name={t.icon} filled={active} /></span>
        <span class="label-m">{t.label}</span>
      </Link>
    );
  });

  return (
    <App.Provider value={state as AppState}>
      <div class="app">
        <nav class="nav-rail" aria-label="Main">
          <div class="logo"><Icon name="fitness" size={32} filled /></div>
          {nav('')}
          <div class="spacer" />
          {state && <button class="icon-btn" aria-label="Settings" onClick={() => setSettings(true)}><Icon name="settings" /></button>}
        </nav>
        <main class="main" key={path}>
          <div class="fade-in">{page}</div>
        </main>
        <nav class="nav-bar" aria-label="Main">{nav('')}</nav>
        {state && <SettingsDialog open={settings} onClose={() => setSettings(false)} state={state} />}
      </div>
    </App.Provider>
  );
}

function Root() {
  const [token, setTok] = useState(getToken());
  const [notice, setNotice] = useState<string | null>(null);
  if (!token) return <Login notice={notice} onToken={(t) => { setToken(t); setTok(t); navigate(location.pathname, true); }} />;
  return <Shell token={token} onSignOut={(why) => { setToken(null); clearCache(); setNotice(why ?? null); setTok(null); }} />;
}

render(<Root />, document.getElementById('app')!);
