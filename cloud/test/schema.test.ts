// One place that notices a new column added in some files but not others: D1 migrations, the Worker's TABLES,
// the phone's cloudRow() functions and the web app's row types.
//
// A new column goes in: the entity's cloudRow() (CloudSync.kt), a D1 migration, TABLES in the Worker and the row
// type in cloud/web/src/api.ts, which these tests check. Also add it to a stronger.py view if useful, and, for an
// editable table, to KINDS in cloud/worker/edit.ts and the table's decoder in CloudSync.kt (*FromCloud), so cloud
// edits round-trip. The Room schema needs a version bump and an AutoMigration.
//
// Deploy what's on master with `gh workflow run deploy-cloud.yml --ref master` (works anywhere), or from a checkout
// with `cd cloud && secrets run -e CLOUDFLARE_API_TOKEN -e CLOUDFLARE_ACCOUNT_ID -- npm run deploy`. The app's own
// tokens are in cloud/.secrets (gitignored, kept in the `secrets` vault).
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { TABLES } from '../worker/index';
import { testDb } from './d1';

const kotlin = readFileSync('../app/src/main/java/app/stronger/data/CloudSync.kt', 'utf8');
const apiTs = readFileSync('web/src/api.ts', 'utf8');

/** Keys a cloudRow() function writes, by receiver type. */
function cloudRowKeys(receiver: string): string[] {
  const body = kotlin.split(`fun ${receiver}.cloudRow()`)[1]?.split(/\n}\n/)[0] ?? '';
  return [...body.matchAll(/put\("([a-z_0-9]+)"/g)].map((m) => m[1]);
}

const ENTITY: Record<string, string> = {
  exercises: 'ExerciseEntity', progressions: 'ProgressionEntity', machines: 'MachineEntity', workouts: 'WorkoutEntity', sets: 'SetEntity', templates: 'TemplateEntity',
  measurements: 'MeasurementEntity', health_days: 'HealthDayEntity', health_sessions: 'HealthSessionEntity',
};
/** The web interface that describes a table's rows. */
const WEB_TYPE: Record<string, string> = {
  exercises: 'Exercise', progressions: 'Progression', machines: 'Machine', workouts: 'Workout', sets: 'WorkoutSet', templates: 'Template',
  measurements: 'Measurement', health_days: 'HealthDay', health_sessions: 'HealthSession',
};

function webKeys(type: string): string[] {
  const body = apiTs.match(new RegExp(`export interface ${type}(?: extends \\w+)? \\{([^}]*)\\}`))?.[1] ?? '';
  return [...body.matchAll(/^\s+([a-z_0-9]+)\??:/gm)].map((m) => m[1]);
}

const STEPS = 'the places disagree about this table\'s columns: the top of cloud/test/schema.test.ts lists every place a column goes';

describe('cloud schema', () => {
  const { sqlite } = testDb();

  for (const [table, cols] of Object.entries(TABLES)) {
    describe(table, () => {
      it('has the migrated columns in TABLES', () => {
        const migrated = (sqlite.prepare(`PRAGMA table_info(${table})`).all() as { name: string }[]).map((c) => c.name);
        expect([...cols].sort(), STEPS).toEqual(migrated.sort());
      });

      it('is what the phone sends', () => {
        expect(cloudRowKeys(ENTITY[table]).sort(), STEPS).toEqual([...cols].sort());
      });

      it('is what the web types describe', () => {
        expect(webKeys(WEB_TYPE[table]).sort(), STEPS).toEqual([...cols].sort());
      });
    });
  }
});
