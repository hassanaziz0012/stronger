// Test 21: the website shows my training.
// Playwright against the built web app (npm run build) served by the real Worker running locally,
// filled through POST /api/sync with 35 workouts. Fails on any browser console error.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { call, startWorker, TOKENS, waitFor } from './harness.mjs';
import { FILLERS, HEAVY_ID, loadHistory } from './data.mjs';

const PORT = Number(process.env.E2E_CLOUD_PORT_21 ?? 8791);
const T = 20_000;

test('21. the website shows my training', { timeout: 300_000 }, async (t) => {
  const worker = await startWorker(PORT);
  const browser = await chromium.launch();
  t.after(async () => {
    await browser.close().catch(() => {});
    await worker.stop();
  });
  const url = worker.url;
  const loaded = await loadHistory(url);
  assert.equal(loaded.workouts, FILLERS + 1);
  assert.ok(loaded.workouts > 30, 'the test needs more than one page of history');
  assert.equal(loaded.counts.workouts, loaded.workouts);
  assert.equal(loaded.counts.sets, loaded.sets);

  await t.test('the API refuses a wrong token and serves the read token', async () => {
    for (const token of [undefined, 'wrong-token', TOKENS.sync + 'x']) {
      assert.equal((await call(url, '/api/ping', { token })).status, 401, `token ${token}`);
      assert.equal((await call(url, '/api/workouts', { token })).status, 401, `token ${token}`);
    }
    const ping = await call(url, '/api/ping', { token: TOKENS.read });
    assert.equal(ping.status, 200);
    assert.equal(ping.body.scope, 'read');
    const list = await call(url, '/api/workouts?limit=100', { token: TOKENS.read });
    assert.equal(list.status, 200);
    assert.equal(list.body.workouts.length, loaded.workouts);
    assert.equal(list.body.workouts[0].name, 'Heavy Bench Day');
    // The read token reads; it can't write.
    assert.equal((await call(url, '/api/sync', { token: TOKENS.read, method: 'POST', body: { reset: true } })).status, 403);
    assert.equal((await call(url, '/api/workouts', { token: TOKENS.read })).status, 200);
  });

  const context = await browser.newContext({ locale: 'en-US', timezoneId: 'UTC', viewport: { width: 1280, height: 900 } });
  const page = await context.newPage();
  const problems = [];
  page.on('console', (m) => { if (m.type() === 'error') problems.push(`console.error: ${m.text()}`); });
  page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
  // A navigation or reload cancels requests still in flight (ERR_ABORTED); that is not an app error.
  page.on('requestfailed', (r) => { if (!/ERR_ABORTED/.test(r.failure()?.errorText ?? '')) problems.push(`request failed: ${r.url()} ${r.failure()?.errorText}`); });
  const noProblems = (when) => assert.deepEqual(problems, [], `browser errors ${when}`);
  const rail = page.locator('nav.nav-rail');
  const main = page.locator('main.main');
  const goTab = async (label, title) => {
    await rail.getByRole('link', { name: label }).click();
    await main.locator('.top-bar .title', { hasText: new RegExp(`^${title}$`) }).waitFor({ timeout: T });
  };
  const statText = (label) => main.locator('.stat', { has: page.locator('.label-m', { hasText: new RegExp(`^${label}$`) }) }).innerText();

  await t.test('sign in: a wrong token and the phone token are refused, the read token works', async () => {
    await page.goto(url);
    const input = page.getByPlaceholder('Access token');
    await input.waitFor({ timeout: T });
    await input.fill('wrong-token');
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByText('That token was not accepted.').waitFor({ timeout: T });
    // The browser logs the expected 401 itself; it is the only error allowed in this test.
    await waitFor('the 401 to be logged', () => problems.some((p) => /401/.test(p)), 5_000);
    const expected = problems.filter((p) => /401/.test(p));
    assert.equal(expected.length, 1, `exactly one 401 from the wrong token, got: ${problems}`);
    problems.length = 0;
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), null);

    await input.fill(TOKENS.sync);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByText("That is the phone's write token").waitFor({ timeout: T });
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), null);

    await input.fill(TOKENS.edit);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByText('That token can change your data').waitFor({ timeout: T });
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), null);

    await input.fill(TOKENS.read);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await main.locator('.top-bar .title', { hasText: /^Overview$/ }).waitFor({ timeout: T });
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), TOKENS.read);
    noProblems('after sign in');
  });

  await t.test('overview: totals, recent workouts and records', async () => {
    const workouts = await statText('Workouts');
    assert.match(workouts, /35/, workouts);
    assert.match(await statText('Time trained'), /35\s*h/);
    const volume = await statText('Volume lifted');
    assert.match(volume, /35\.7k\s*kg/, volume);
    assert.match(volume, /71 sets/, volume);
    await main.getByText('Recent workouts').waitFor({ timeout: T });
    const heavy = main.locator('a.card', { hasText: 'Heavy Bench Day' });
    await heavy.waitFor({ timeout: T });
    assert.equal(await main.locator('a.card[href^="/workouts/"]').count(), 4, 'four recent workouts');
    const heavyText = await heavy.innerText();
    assert.match(heavyText, /2 × Bench Press \(Barbell\)/);
    assert.match(heavyText, /1 × Squat \(Barbell\)/);
    assert.match(heavyText, /1,700 kg/);
    assert.match(heavyText, /3 sets/);
    const record = main.locator('.seg a', { hasText: 'Bench Press (Barbell)' });
    await record.waitFor({ timeout: T });
    assert.match(await record.innerText(), /Est\. 1RM, Weight/);
    noProblems('on the overview');
  });

  await t.test('history: 30 workouts, then "Load older workouts" brings the rest', async () => {
    await goTab('History', 'History');
    const cards = main.locator('a.card[href^="/workouts/"]');
    await cards.first().waitFor({ timeout: T });
    assert.equal(await cards.count(), 30);
    assert.equal(await main.getByText(`Filler ${FILLERS}`).count(), 0, 'the oldest workout is on the second page');
    await main.getByRole('button', { name: 'Load older workouts' }).click();
    await main.locator('a.card', { hasText: `Filler ${FILLERS}` }).waitFor({ timeout: T });
    assert.equal(await cards.count(), 35);
    assert.equal(await main.getByRole('button', { name: 'Load older workouts' }).count(), 0, 'no more to load');
    noProblems('on history');
  });

  await t.test('a workout opens with its sets, and a deep link survives a reload', async () => {
    await main.locator('a.card', { hasText: 'Heavy Bench Day' }).click();
    await main.locator('.top-bar .title', { hasText: /^Heavy Bench Day$/ }).waitFor({ timeout: T });
    assert.equal(new URL(page.url()).pathname, `/workouts/${HEAVY_ID}`);
    const check = async () => {
      assert.match(await statText('Duration'), /1h/);
      assert.match(await statText('Volume'), /1,700\s*kg/);
      const sets = await statText('Sets');
      assert.match(sets, /3/);
      assert.match(sets, /2 exercises/);
      assert.match(await statText('Records'), /1/);
      await main.getByText('Felt strong').waitFor({ timeout: T });
      const bench = main.locator('.card', { has: page.locator('a', { hasText: 'Bench Press (Barbell)' }) });
      assert.match(await bench.innerText(), /100 kg × 5/);
      assert.match(await main.locator('.card', { hasText: 'Squat (Barbell)' }).last().innerText(), /140 kg × 5/);
    };
    await check();
    await page.reload();
    await main.locator('.top-bar .title', { hasText: /^Heavy Bench Day$/ }).waitFor({ timeout: T });
    assert.equal(new URL(page.url()).pathname, `/workouts/${HEAVY_ID}`);
    await check();
    await page.goto(`${url}/exercises/1`);
    await main.locator('.top-bar .title', { hasText: /^Bench Press \(Barbell\)$/ }).waitFor({ timeout: T });
    await page.goto(`${url}/nowhere/at/all`);
    await page.getByText('Nothing here.').waitFor({ timeout: T });
    noProblems('on deep links');
  });

  await t.test('exercises: the list, a search, and one exercise with its records', async () => {
    await goTab('Exercises', 'Exercises');
    await main.locator('.exercise-grid a', { hasText: 'Bench Press (Barbell)' }).waitFor({ timeout: T });
    assert.equal(await main.locator('.exercise-grid a', { hasText: 'Zottman Curl' }).count(), 0, 'never done, hidden by "Done before"');
    await main.getByRole('button', { name: 'Done before' }).click();
    await main.locator('.exercise-grid a', { hasText: 'Zottman Curl' }).waitFor({ timeout: T });
    await main.getByPlaceholder('Search exercises').fill('squat');
    await page.waitForFunction(() => document.querySelectorAll('.exercise-grid a').length === 1);
    assert.match(await main.locator('.exercise-grid a').innerText(), /Squat \(Barbell\)/);
    await main.getByPlaceholder('Search exercises').fill('');
    await main.locator('.exercise-grid a', { hasText: 'Bench Press (Barbell)' }).click();
    await main.locator('.top-bar .title', { hasText: /^Bench Press \(Barbell\)$/ }).waitFor({ timeout: T });
    assert.match(await main.innerText(), /35 workouts/);
    assert.match(await statText('Est. 1RM'), /116\.7 kg/);
    assert.match(await statText('Heaviest'), /100 kg/);
    assert.match(await statText('Best set volume'), /500 kg/);
    assert.match(await statText('Best workout volume'), /1k kg|1,000 kg/);
    await main.getByText('Rep records').waitFor({ timeout: T });
    assert.ok((await main.locator('.card a.row', { hasText: 'Heavy Bench Day' }).count()) >= 1, 'the heavy day is in the exercise history');
    noProblems('on exercises');
  });

  await t.test('body, health and templates show their data', async () => {
    await goTab('Body', 'Body');
    const entries = main.locator('.seg .title-s');
    await entries.first().waitFor({ timeout: T });
    assert.deepEqual(await entries.allInnerTexts(), ['81 kg', '80.5 kg']);

    await goTab('Health', 'Health');
    const steps = main.locator('.stat', { has: page.locator('.label-m', { hasText: /^Steps per day$/ }) });
    await steps.waitFor({ timeout: T });
    assert.match(await steps.innerText(), /9,000/); // today's steps are still growing, so not counted
    await main.getByText('Evening Jog').waitFor({ timeout: T });

    await goTab('Templates', 'Templates');
    const card = main.locator('.card', { hasText: 'Push Day' });
    await card.waitFor({ timeout: T });
    assert.match(await card.innerText(), /Bench Press \(Barbell\)\s*3 sets/);
    await goTab('Overview', 'Overview');
    noProblems('on body, health and templates');
  });

  await t.test('settings: switching to lbs changes what the pages show', async () => {
    await rail.getByRole('button', { name: 'Settings' }).click();
    const dialog = page.locator('dialog[open]');
    await dialog.waitFor({ timeout: T });
    assert.match(await dialog.innerText(), /Last synced from your phone/);
    await dialog.getByRole('radio', { name: 'lbs' }).click();
    await dialog.getByRole('button', { name: 'Done' }).click();
    await dialog.waitFor({ state: 'detached', timeout: T }).catch(() => {});
    await page.waitForFunction(() => !document.querySelector('dialog[open]'));
    assert.match(await statText('Volume lifted'), /78\.7k\s*lbs/);
    await rail.getByRole('button', { name: 'Settings' }).click();
    await dialog.waitFor({ timeout: T });
    await dialog.getByRole('radio', { name: 'kg' }).click();
    await dialog.getByRole('button', { name: 'Done' }).click();
    await page.waitForFunction(() => !document.querySelector('dialog[open]'));
    noProblems('in settings');
  });

  await t.test('sign out returns to the login page and forgets the token', async () => {
    await rail.getByRole('button', { name: 'Settings' }).click();
    await page.locator('dialog[open]').getByRole('button', { name: 'Sign out' }).click();
    await page.getByPlaceholder('Access token').waitFor({ timeout: T });
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), null);
    await page.reload();
    await page.getByPlaceholder('Access token').waitFor({ timeout: T });
    await page.goto(`${url}/workouts/${HEAVY_ID}`);
    await page.getByPlaceholder('Access token').waitFor({ timeout: T });
    assert.equal(await page.getByText('Heavy Bench Day').count(), 0, 'no data without a token');
    noProblems('after sign out');
  });

  await context.close();
});
