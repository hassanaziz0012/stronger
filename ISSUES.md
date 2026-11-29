# Stronger: audit findings

Audit of the Android app (`app/`), the cloud Worker and web app (`cloud/`) and the release script, done 2026-11-28 against `0a26346`. All other issues have been fixed and removed; the remaining one keeps its original number.

Issues are sorted from most to least important. Each one has:

- **In plain terms**: what it means for someone using the app.
- **Details**: where it is and how to fix it, for whoever picks it up.

Priorities: **P1** can lose or corrupt your data, or makes the app show you wrong numbers. **P2** is a real bug or risk with a narrower impact. **P3** is minor: small bugs, slowness, or untidy code. **P4** is dead code and cleanup.

---

## P2: Real bugs and risks with narrower impact

### 11. Whole-history loading and full cloud re-hash (optional follow-up)

**In plain terms:** The slow-screen and freeze problems are mostly fixed: analysis and import/export now run off the main thread, and the screens share one query. What remains is that the app still loads every set you've ever logged into memory, and the cloud sync still re-checks every row after each change. Only a very long history would notice.

**Details:**
- Replace loading all sets (`repo.allSets`) with targeted SQL: aggregates per exercise, per-month queries, `LIMIT`.
- `CloudSync.snapshot()` (`data/CloudSync.kt`) still reads, encodes and hashes every row on each sync. Send only changed tables, or keep an `updated_at` column.
