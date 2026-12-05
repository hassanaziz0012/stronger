# Stronger: audit findings

Audit done 2026-12-05 against `01de3b2`. All P2 and P3 issues and all agent-doc items (A1–A9) were fixed the same day, and the Strong CSV import was removed, which also retired its issue (#19). This file lists only what remains. Numbers match the original audit.

Each item has:

- **In plain terms**: what it means for someone using the app.
- **Details**: where it is and how to fix it, for whoever picks it up.

Effort: **S** = under an hour, **M** = a few hours.

---

## Needs you

### Redeploy the cloud Worker and web app
**In plain terms:** The server and website fixes (stricter checks, correct time zones on the Health page, paging and security headers) only take effect once they are uploaded.

```bash
cd cloud && npm run deploy
```

- The Worker now rejects sync rows that are missing a column. The current app sends every column, but older app builds would get errors, so install the new app too.
- After deploying, open the web app and check it still loads under the new Content-Security-Policy in `cloud/web/public/_headers`.

---

## Left over from fixes (P3)

### 17. The pool editor can still save over an unreadable pool (S)
**In plain terms:** If a pool template were ever corrupted, opening and saving it in the editor would replace it with an empty one. Finishing a workout no longer does this.
- `mergeIntoPool` now refuses to merge into a template it can't decode. `saveTemplate` and the editor still treat a decode failure as an empty list.

### 34. Two small duplications kept on purpose (S)
**In plain terms:** Two bits of near-identical code were left separate because they behave differently.
- The `Stepper` in `ui/workout/TargetsSheet.kt` and the one in `ui/profile/SettingsScreen.kt` differ in button type, text style and signature.
- `Bests.with` in `SessionOps.kt` keeps its own max logic. `computePrMasks` and `recordChance` now share `beatsBest`.

### 35. `ExerciseBlock` is still long (M)
**In plain terms:** One screen component is still a large block of code, which makes it harder to change safely.
- The menu and dialogs were extracted, but `ExerciseBlock` is about 260 lines, mostly the set list.

### 38. Cloud sync still re-checks whole tables (M)
**In plain terms:** Loading your whole history and re-checking every cloud row on every change are both fixed. A sync now re-checks only the kinds of data that changed (e.g. all sets after you log one), not just the changed rows.
- Routine syncs snapshot only the tables Room's `InvalidationTracker` reports as dirty. The first sync after launch, verify syncs (periodic and manual) and resets still do a full pass.
- Going further needs an `updated_at` column, which means a schema change.
- `ActiveWorkout.refreshHistory` still loads all workouts (not sets) with set counts for the pace estimate.

---

## P4: Cleanup

### 39. Test-only code (S)
**In plain terms:** One small function exists only so a test can call it.
- `HealthSync.averageSleepMinutes` (`health/HealthSync.kt:528`) is used only by `IssuesFixTest`.

---

## Checked and not real

These were marked *plausible* in the audit and turned out not to be problems:

- **#37, D1 query cap:** a sync is one `db.batch()`, which counts as one query. The 2 MB bound-value limit was real and is fixed by chunking statements by size.
