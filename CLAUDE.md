# Stronger

Android workout tracker (Kotlin, Compose, Material 3 Expressive). Features and layout: README.md.

## Build and test

Low-RAM machine (flags live in gradle.properties). Never run an emulator: it can't handle one. Test on the user's Pixel 9 over wireless adb.

```bash
scripts/check.sh            # schema guard, unit tests, debug build
scripts/screenshot.sh --help # a PNG of any screen on made-up data, no phone needed (works in cloud sessions)
scripts/release.sh --help   # tests, release build, install and launch on the phone; --publish bumps the version, commits, tags, pushes and creates the GitHub release (needs a clean tree, so commit first)
scripts/release.sh --publish --ci # the same release built and tagged on GitHub, by pushing master only: use this in cloud sessions (they can't push tags) and on the laptop
scripts/ship.sh "Title" # ships a finished branch (check, push, PR against `master`, wait about 5 min for GitHub's checks, squash-merge)
```

If `adb devices` shows nothing, ask the user to reconnect. For on-device UI checks, use the `device-tester` agent (Haiku).

## Notes
- After making any changes, respond with a before/after screenshot of the new feature, bug fix, etc. in the app instead of explaining the change you made.
- M3 Expressive APIs come from material3 1.5.0-beta01.
- The live workout is `ActiveWorkout` (mirrored to `files/active_session.json`); templates and history edits use `LocalEditor`. Both implement `SessionStore`, and all edits are pure functions in `SessionOps.kt`.
- Weights are stored in kg; convert only for display/input.
- Room schema changes need a version bump plus an `AutoMigration` (schemas are exported to `app/schemas`); the phone has real data. MigrationTest checks the migrations; `scripts/schema-guard.sh` catches a rewritten schema file (run it after a build; on CI it also compares with the last release).
- Cloud sync mirrors Room to `cloud/` (Worker + D1). Before adding a column, read the steps (and how to deploy) at the top of `cloud/test/schema.test.ts`.
- End-to-end tests (Maestro, on GitHub's emulators only): `e2e/README.md`. Changing words or steps on screen can break a flow, so update it in the same change. A pull request's whole run is meant to take 5 minutes; "How it stays fast" in that README says what that rests on.
