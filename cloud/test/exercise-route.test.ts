import { describe, expect, it } from 'vitest';
import worker from '../worker/index';
import { testDb } from './d1';

// Workers' crypto has timingSafeEqual; Node's doesn't.
Object.defineProperty(crypto.subtle, 'timingSafeEqual', {
  value: (a: ArrayBuffer, b: ArrayBuffer) => Buffer.from(a).equals(Buffer.from(b)),
  configurable: true,
});

describe('GET /api/exercises/:id', () => {
  it("sends that exercise's progressions, easiest first", async () => {
    const { db, sqlite } = testDb();
    sqlite.exec(`INSERT INTO exercises (id, name, body_part, equipment, tracking) VALUES (1, 'Pull-up', 'BACK', 'REPS_ONLY', 'REPS')`);
    sqlite.exec(`INSERT INTO progressions (id, exercise_id, position, name) VALUES (1, 1, 1, 'Full'), (2, 1, 0, 'Negative'), (3, 2, 0, 'Other')`);
    const env = { DB: db, ASSETS: {} as Fetcher, SYNC_TOKEN: 'write', READ_TOKEN: 'read' };
    const res = await worker.fetch(new Request('https://x.test/api/exercises/1', { headers: { authorization: 'Bearer read' } }), env);
    const body = (await res.json()) as { progressions: { name: string }[] };
    expect(body.progressions.map((p) => p.name)).toEqual(['Negative', 'Full']);
  });
});
