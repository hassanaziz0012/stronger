# Stronger

Android workout tracker (Kotlin, Compose, Material 3 Expressive). Features and layout: README.md.

## Build and test

Low-RAM machine (flags live in gradle.properties). Never run an emulator: it can't handle one (a hook blocks it). Test on the user's Pixel 9 over wireless adb.

```bash
scripts/check.sh            # schema guard, unit tests, debug build
scripts/release.sh --help   # tests, release build, install and launch on the phone; --publish bumps the version, commits, tags, pushes and creates the GitHub release (needs a clean tree, so commit first)
```

If `adb devices` shows nothing, ask the user to reconnect. For on-device UI checks, use the `device-tester` agent (Haiku).

## Notes
- After making any changes, respond with a before/after screenshot of the new feature, bug fix, etc. in the app instead of explaining the change you made.
- M3 Expressive APIs come from material3 1.5.0-beta01.
- The live workout is `ActiveWorkout` (mirrored to `files/active_session.json`); templates and history edits use `LocalEditor`. Both implement `SessionStore`, and all edits are pure functions in `SessionOps.kt`.
- Weights are stored in kg; convert only for display/input.
- Room schema changes need a version bump plus an `AutoMigration` (schemas are exported to `app/schemas`); the phone has real data. MigrationTest and `scripts/schema-guard.sh` check this.
- Bottom sheets with text fields: use `TextInputSheet` (`SourceRulesTest` enforces it, and the `SwipeToDismissBox` / `IntrinsicSize` rule).
- Cloud sync mirrors Room to `cloud/` (Worker + D1). A new column goes in the entity's `cloudRow()`, a D1 migration, the Worker's `TABLES` and `cloud/web/src/api.ts`; `cloud/test/schema.test.ts` (run by `scripts/check.sh`) checks they agree. Add it to a `stronger.py` view if useful, and, for an editable table, to `KINDS` in `cloud/worker/edit.ts` and the table's decoder in `CloudSync.kt` (`*FromCloud`), so cloud edits round-trip. Deploy with `cd cloud && npm run deploy`; tokens are in `cloud/.secrets` (gitignored).

## Cloud sessions
- The `SessionStart` hook runs `scripts/cloud-setup.sh` when `CLAUDE_CODE_REMOTE=true` (SDK, licences, `local.properties`, Maven mirror, Gradle warm-up; log in `/tmp/stronger-setup.log`). Don't set any of this up by hand.
- Default branch is `master`. No adb in the cloud: verify with `scripts/check.sh`, and hand UI/device checks to a local session.
- "Deploy": `cloud/` changes via `npm run deploy` (needs secrets); app changes via `scripts/release.sh --publish`.
