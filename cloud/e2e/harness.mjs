// Shared helpers for the cloud end-to-end tests (21 and 22): runs the real Worker locally with
// made-up tokens and a throwaway local D1 database. Only --local: nothing here touches Cloudflare.
// Never use `npm run migrate`, `npm run deploy` or --remote, and never read cloud/.secrets.
import { spawn, spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, openSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

export const CLOUD_DIR = join(dirname(fileURLToPath(import.meta.url)), '..');
export const TOKENS = { sync: 'e2e-sync-token', edit: 'e2e-edit-token', read: 'e2e-read-token' };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Polls [fn] until it returns something truthy (or throws no more), up to [timeoutMs]. */
export async function waitFor(what, fn, timeoutMs = 30_000, everyMs = 200) {
  const deadline = Date.now() + timeoutMs;
  let last;
  for (;;) {
    try {
      const v = await fn();
      if (v) return v;
    } catch (e) {
      last = e;
    }
    if (Date.now() >= deadline) throw new Error(`gave up after ${timeoutMs}ms waiting for ${what}${last ? `: ${last.message}` : ''}`);
    await sleep(everyMs);
  }
}

const live = new Set();
function killAll() {
  for (const w of live) w.killSync();
}
process.on('exit', killAll);
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => { killAll(); process.exit(1); });

/** Starts `wrangler dev --local` on [port] with fresh migrated state. Returns { url, stop, log }. */
export async function startWorker(port) {
  const state = mkdtempSync(join(tmpdir(), 'stronger-cloud-e2e-'));
  const logPath = join(state, 'worker.log');
  const logFd = openSync(logPath, 'a');
  const env = { ...process.env, WRANGLER_SEND_METRICS: 'false', CI: '1', NO_COLOR: '1' };
  const run = (args) => spawnSync('npx', ['--no-install', 'wrangler', ...args], { cwd: CLOUD_DIR, env, stdio: ['ignore', logFd, logFd] });
  const mig = run(['d1', 'migrations', 'apply', 'stronger', '--local', '--persist-to', state]);
  if (mig.status !== 0) throw new Error(`migrations failed:\n${readFileSync(logPath, 'utf8')}`);

  // detached: the child leads its own process group, so killing -pid also takes workerd down.
  const child = spawn('npx', ['--no-install', 'wrangler', 'dev', '--local', '--ip', '127.0.0.1', '--port', String(port), '--persist-to', state,
    '--var', `SYNC_TOKEN:${TOKENS.sync}`, '--var', `EDIT_TOKEN:${TOKENS.edit}`, '--var', `READ_TOKEN:${TOKENS.read}`],
    { cwd: CLOUD_DIR, env, detached: true, stdio: ['ignore', logFd, logFd] });
  let stopped = false;
  const killSync = () => {
    if (stopped) return;
    stopped = true;
    try { process.kill(-child.pid, 'SIGTERM'); } catch { /* already gone */ }
    live.delete(handle);
    rmSync(state, { recursive: true, force: true });
  };
  const handle = { killSync };
  live.add(handle);

  const url = `http://127.0.0.1:${port}`;
  try {
    await waitFor('the Worker to answer', async () => (await fetch(`${url}/api/ping`, { headers: { authorization: `Bearer ${TOKENS.sync}` } })).ok, 90_000, 500);
  } catch (e) {
    const log = readFileSync(logPath, 'utf8').slice(-3000);
    killSync();
    throw new Error(`${e.message}\n--- worker log ---\n${log}`);
  }
  return { url, stop: async () => { killSync(); await sleep(200); }, log: () => readFileSync(logPath, 'utf8') };
}

/** A call to the local Worker. Returns { status, body } (body parsed as JSON when it is). */
export async function call(url, path, { token, method = 'GET', body } = {}) {
  const res = await fetch(`${url}${path}`, {
    method,
    headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let parsed = text;
  try { parsed = JSON.parse(text); } catch { /* not JSON */ }
  return { status: res.status, body: parsed };
}

/** Table columns as the Worker reports them (from /api/export), so rows can be built without copying the schema. */
export async function columnsOf(url) {
  const { status, body } = await call(url, '/api/export', { token: TOKENS.read });
  if (status !== 200) throw new Error(`/api/export answered ${status}`);
  return body.columns;
}

const DEFAULTS = { notes: '', is_custom: 0, is_archived: 0, is_pool: 0, position: 0, pr_mask: 0, exercise_note: '', pause_reps: '[]', exercises: '[]', type: 'NORMAL' };

/** A full row for [table]: every column the Worker expects, NULL (or a sensible default) unless given. */
export function row(columns, table, values) {
  const out = {};
  for (const c of columns[table]) out[c] = Object.hasOwn(values, c) ? values[c] : (DEFAULTS[c] ?? null);
  for (const k of Object.keys(values)) if (!columns[table].includes(k)) throw new Error(`${table} has no column ${k}`);
  return out;
}
