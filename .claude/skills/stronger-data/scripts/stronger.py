#!/usr/bin/env python3
"""
Read and change the Stronger app's cloud data (workouts, sets, body measurements, Health Connect days).

Every read command first refreshes a local SQLite copy from the cloud's /api/export when it is
older than 15 minutes (pass --refresh to force, --offline to skip), then answers from that copy.
`edit`, `undo` and `edits` change the cloud copy through /api/edit; the phone picks the changes up
on its next sync. Python standard library only. Run with --help, or `<command> --help`.
"""

from __future__ import annotations

import argparse
import csv
import http.client
import json
import os
import re
import sqlite3
import sys
import tempfile
import time
import urllib.error
import urllib.request
from urllib.parse import urlsplit
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

REPO = Path(__file__).resolve().parents[4]
SECRETS = REPO / "cloud" / ".secrets"
# Environment variables override the server address, tokens and cache file:
# STRONGER_URL, STRONGER_READ_TOKEN, STRONGER_WRITE_TOKEN (EDIT_TOKEN) and STRONGER_CACHE.
# When STRONGER_URL is set, cloud/.secrets is never opened and both tokens must come from the environment.
CACHE = Path(os.environ.get("STRONGER_CACHE") or Path(os.environ.get("XDG_CACHE_HOME", Path.home() / ".cache")) / "stronger-data" / "stronger.db")
MAX_AGE_S = 15 * 60
QUERY_TIMEOUT_S = 20

PR_BITS = [(1, "weight"), (2, "1RM"), (4, "volume"), (8, "reps"), (16, "duration"), (32, "distance"), (64, "least assist")]

VIEWS = """
CREATE VIEW v_sets AS
SELECT s.id AS set_id, s.workout_id, w.date, w.name AS workout, s.exercise_id, e.name AS exercise, p.name AS step, e.body_part, e.equipment,
       e.tracking, s.exercise_index, s.set_index, s.type, s.weight_kg, s.reps, s.straight_reps, s.seconds, s.distance_km, s.rir,
       s.e1rm_kg, s.volume_kg, s.pr_labels AS prs, s.goal, s.goal_kg, s.rest_seconds, s.exercise_note,
       m.name AS machine, s.plates, s.e1rm_plates
FROM sets s JOIN workouts w ON w.id = s.workout_id LEFT JOIN exercises e ON e.id = s.exercise_id
LEFT JOIN progressions p ON p.id = s.progression_id LEFT JOIN machines m ON m.id = s.machine_id;

CREATE VIEW v_progressions AS
SELECT e.name AS exercise, p.position + 1 AS step_number, p.name AS step, p.id = e.current_progression_id AS is_current,
       p.start_goal, p.advance_goal, p.is_archived, p.notes, p.exercise_id, p.id AS progression_id
FROM progressions p JOIN exercises e ON e.id = p.exercise_id;

CREATE VIEW v_workouts AS
SELECT w.id, w.date, w.weekday, w.start_local, w.name, w.duration_min,
       (SELECT COUNT(DISTINCT exercise_id) FROM sets s WHERE s.workout_id = w.id) AS exercises,
       (SELECT COUNT(*) FROM sets s WHERE s.workout_id = w.id AND s.type != 'WARMUP') AS working_sets,
       (SELECT CASE WHEN COUNT(volume_kg) = 0 AND COUNT(CASE WHEN plates IS NOT NULL AND weight_kg IS NULL THEN 1 END) > 0
               THEN NULL ELSE ROUND(COALESCE(SUM(volume_kg), 0)) END FROM sets s WHERE s.workout_id = w.id) AS volume_kg,
       (SELECT COUNT(*) FROM sets s WHERE s.workout_id = w.id AND s.pr_mask != 0) AS pr_sets,
       w.heart_rate_avg AS hr_avg, w.heart_rate_max AS hr_max, w.notes
FROM workouts w;

CREATE VIEW v_health AS
SELECT date, weekday, steps, ROUND(sleep_minutes / 60.0, 2) AS sleep_h, sleep_start_local AS sleep_start, sleep_end_local AS sleep_end,
       sleep_deep_minutes AS deep_min, sleep_light_minutes AS light_min, sleep_rem_minutes AS rem_min, sleep_awake_minutes AS awake_min,
       resting_heart_rate AS resting_hr, heart_rate_min AS hr_min, heart_rate_avg AS hr_avg, heart_rate_max AS hr_max,
       ROUND(hrv_ms, 1) AS hrv_ms, ROUND(spo2, 1) AS spo2, ROUND(active_kcal) AS active_kcal, ROUND(distance_m / 1000.0, 2) AS distance_km,
       exercise_minutes, source
FROM health_days;

CREATE VIEW v_measurements AS
SELECT id, date, time_local, kind, value, CASE WHEN hc_id IS NULL THEN 'stronger' ELSE 'health connect' END AS origin FROM measurements;

CREATE VIEW v_other_workouts AS
SELECT id, date, start_local, duration_min, COALESCE(title, type_label) AS title, type_label, source FROM health_sessions;
"""

# Health metrics for summaries: (label, v_health column, decimals, higher_is_better or None).
HEALTH_METRICS = [
    ("Steps", "steps", 0), ("Sleep (h)", "sleep_h", 2), ("Resting HR", "resting_hr", 0), ("HRV (ms)", "hrv_ms", 1),
    ("Avg HR", "hr_avg", 0), ("SpO2 (%)", "spo2", 1), ("Active kcal", "active_kcal", 0), ("Distance (km)", "distance_km", 2),
    ("Exercise min", "exercise_minutes", 0),
]
# These keep growing through the day, so today's part is left out of their averages (data/HealthHistory.kt).
ONGOING = {"steps", "hr_avg", "active_kcal", "distance_km", "exercise_minutes"}


def die(msg: str, code: int = 1):
    print(f"error: {msg}", file=sys.stderr)
    sys.exit(code)


# ---------------- Fetch ----------------

def secrets(token: str = "READ_TOKEN") -> dict[str, str]:
    env_token = "STRONGER_READ_TOKEN" if token == "READ_TOKEN" else "STRONGER_WRITE_TOKEN"
    if os.environ.get("STRONGER_URL"):
        # The URL comes from the environment: never touch cloud/.secrets, tokens come from env only.
        if not os.environ.get(env_token):
            die(f"{env_token} is required when STRONGER_URL is set")
        return {"URL": os.environ["STRONGER_URL"], token: os.environ[env_token]}
    if not SECRETS.exists():
        die(f"{SECRETS} not found (it holds URL, READ_TOKEN and EDIT_TOKEN)")
    out = {}
    for line in SECRETS.read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip().strip("'\"")
    # READ_TOKEN for reading, EDIT_TOKEN for edits. SYNC_TOKEN (the phone's) is never used here.
    if os.environ.get(env_token):
        out[token] = os.environ[env_token]
    if not out.get("URL") or not out.get(token):
        hint = " (see the Cloud section of the README)" if token == "EDIT_TOKEN" else ""
        die(f"{SECRETS} needs URL and {token}{hint}")
    return out


def base_url(s: dict[str, str]) -> str:
    url = s["URL"].strip().rstrip("/")
    if "://" not in url:
        url = "https://" + url
    parts = urlsplit(url)
    if parts.scheme == "https" and parts.hostname:
        return url
    # Plain http is accepted only for a local Worker on this machine.
    if parts.scheme == "http" and parts.hostname in ("localhost", "127.0.0.1"):
        return url
    die("the cloud URL must be https:// (the token is sent with every request)")


def download() -> dict:
    s = secrets()
    req = urllib.request.Request(f"{base_url(s)}/api/export", headers={
        "Authorization": f"Bearer {s['READ_TOKEN']}", "User-Agent": "stronger-data-skill"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        hint = " (is the Worker deployed with /api/export? cd cloud && npm run deploy)" if e.code == 404 else ""
        raise Unreachable(f"cloud returned HTTP {e.code}{hint}: {e.read()[:200].decode(errors='replace')}")
    # OSError covers URLError, timeouts and dropped connections; HTTPException a reply cut short.
    except (OSError, http.client.HTTPException, json.JSONDecodeError) as e:
        raise Unreachable(f"could not reach the cloud: {getattr(e, 'reason', e)}")


class Unreachable(Exception):
    pass


def local(ms, tz: ZoneInfo) -> datetime | None:
    return None if ms is None else datetime.fromtimestamp(ms / 1000, tz)


def build(data: dict, path: Path):
    meta = data.get("meta", {})
    tz = ZoneInfo(meta.get("timezone") or "UTC")
    path.parent.mkdir(parents=True, exist_ok=True)
    # A private temp file per run, so two runs never write the same file.
    fd, tmp_name = tempfile.mkstemp(prefix="stronger-", suffix=".tmp", dir=path.parent)
    os.close(fd)
    tmp = Path(tmp_name)
    db = sqlite3.connect(tmp)
    tables = data["tables"]
    exercises = {e["id"]: e for e in tables.get("exercises", [])}
    extra = {
        "workouts": ["date", "weekday", "start_local", "end_local", "duration_min"],
        "sets": ["straight_reps", "e1rm_kg", "e1rm_plates", "volume_kg", "pr_labels"],
        "measurements": ["date", "time_local"],
        "health_days": ["weekday", "sleep_start_local", "sleep_end_local"],
        "health_sessions": ["date", "start_local", "duration_min"],
    }
    # Columns come from the export itself (`columns`, else the first row), so a new cloud column needs no change here.
    for name, rows in tables.items():
        cols = list(data.get("columns", {}).get(name) or [])
        cols = cols + [k for k in (rows[0] if rows else {}) if k not in cols]
        if "id" in cols:
            cols.remove("id")
        cols = ["id"] + cols
        allcols = cols + extra.get(name, [])
        for r in rows:
            if name in ("workouts", "health_sessions"):
                st, en = local(r["started_at"], tz), local(r["ended_at"], tz)
                r["date"], r["start_local"] = st.date().isoformat(), st.strftime("%Y-%m-%d %H:%M")
                r["duration_min"] = round(max(0, r["ended_at"] - r["started_at"] - (r.get("paused_ms") or 0)) / 60000)
                if name == "workouts":
                    r["weekday"], r["end_local"] = st.strftime("%a"), en.strftime("%Y-%m-%d %H:%M")
            elif name == "measurements":
                t = local(r["taken_at"], tz)
                r["date"], r["time_local"] = t.date().isoformat(), t.strftime("%H:%M")
            elif name == "health_days":
                r["weekday"] = date.fromisoformat(r["date"]).strftime("%a")
                r["sleep_start_local"] = local(r["sleep_start"], tz).strftime("%m-%d %H:%M") if r.get("sleep_start") else None
                r["sleep_end_local"] = local(r["sleep_end"], tz).strftime("%m-%d %H:%M") if r.get("sleep_end") else None
            elif name == "sets":
                pause = r.get("pause_reps") or "[]"
                pause = json.loads(pause) if isinstance(pause, str) else pause
                reps, w = r.get("reps") or 0, r.get("weight_kg") or 0
                r["straight_reps"] = max(reps - sum(pause), 0) if r.get("reps") is not None else None
                sr = r["straight_reps"] or 0
                e1rm = lambda load: round(load if sr == 1 else load * (1 + sr / 30), 1) if load > 0 and sr > 0 else None
                ex = exercises.get(r["exercise_id"], {})
                # On assisted lifts the load is the help given, so neither a 1RM nor a volume of it means anything.
                assisted = ex.get("equipment") == "ASSISTED_BODYWEIGHT"
                r["e1rm_kg"], r["e1rm_plates"] = (None, None) if assisted else (e1rm(w), e1rm(r.get("plates") or 0))
                counts = ex.get("tracking") == "WEIGHT_REPS" and not assisted and r["type"] != "WARMUP"
                # Unknown, not zero, while a plate's weight isn't known.
                unweighed = r.get("plates") is not None and r.get("weight_kg") is None
                r["volume_kg"] = round(w * reps, 1) if counts and not unweighed else None
                r["pr_labels"] = ", ".join(l for b, l in PR_BITS if (r.get("pr_mask") or 0) & b) or None
        # The ids that are looked up by must be INTEGER like the ids they match, or SQLite can't use their index.
        types = {"id": " INTEGER PRIMARY KEY", "workout_id": " INTEGER", "exercise_id": " INTEGER"}
        db.execute(f"CREATE TABLE {name} ({', '.join(c + types.get(c, '') for c in allcols)})")
        db.executemany(f"INSERT INTO {name} VALUES ({', '.join('?' * len(allcols))})",
                       [[r.get(c) for c in allcols] for r in rows])
    # Exports from before progressions existed: give the views empty columns to join.
    if "progressions" not in tables:
        db.execute("CREATE TABLE progressions (id INTEGER PRIMARY KEY, exercise_id, position, name, notes, start_goal, advance_goal, is_archived)")
    # And from before plates.
    if "machines" not in tables:
        db.execute("CREATE TABLE machines (id INTEGER PRIMARY KEY, name, plate_kg, is_archived)")
    for table, col in (("sets", "progression_id"), ("exercises", "current_progression_id"), ("exercises", "current_machine_id"),
                       ("sets", "machine_id"), ("sets", "plates"), ("sets", "goal_plates")):
        if col not in [r[1] for r in db.execute(f"PRAGMA table_info({table})")]:
            db.execute(f"ALTER TABLE {table} ADD COLUMN {col}")
    db.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
    meta = dict(meta, exported_at=str(data.get("exported_at", int(time.time() * 1000))))
    db.executemany("INSERT INTO meta VALUES (?, ?)", meta.items())
    db.executescript(VIEWS)
    # v_workouts looks sets up once per workout: without these, listing slows with the square of the history.
    db.execute("CREATE INDEX sets_workout ON sets(workout_id)")
    db.execute("CREATE INDEX sets_exercise ON sets(exercise_id)")
    db.commit()
    db.close()
    os.chmod(tmp, 0o600)
    os.replace(tmp, path)


def ensure(args) -> sqlite3.Connection:
    stale = not CACHE.exists() or time.time() - CACHE.stat().st_mtime > MAX_AGE_S
    if getattr(args, "refresh", False) or (stale and not getattr(args, "offline", False)):
        CACHE.parent.mkdir(parents=True, exist_ok=True)
        os.chmod(CACHE.parent, 0o700)
        try:
            build(download(), CACHE)
        except Unreachable as e:
            if not CACHE.exists():
                die(str(e))
            print(f"warning: {e}; using the local copy from {ago_file()}", file=sys.stderr)
    if not CACHE.exists():
        die("no local copy yet; run without --offline")
    os.chmod(CACHE, 0o600)
    # mode=ro is the real guard: the connection cannot write the file. query_only and the timeout are belt and braces.
    db = sqlite3.connect(f"file:{CACHE}?mode=ro", uri=True)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA query_only = 1")
    deadline = time.monotonic() + QUERY_TIMEOUT_S
    db.set_progress_handler(lambda: 1 if time.monotonic() > deadline else 0, 100_000)
    return db


def ago_file() -> str:
    mins = int((time.time() - CACHE.stat().st_mtime) / 60)
    return f"{mins} minutes ago" if mins < 120 else f"{mins // 60} hours ago"


# ---------------- Output ----------------

def fmt(v, decimals=None) -> str:
    if v is None:
        return "-"
    if isinstance(v, float):
        if decimals is not None:
            return f"{v:.{decimals}f}"
        return str(int(v)) if v.is_integer() else f"{v:.2f}".rstrip("0").rstrip(".")
    return str(v)


def unique(cols) -> list[str]:
    """Later duplicates get a suffix (name, name_2), so no column hides another in any format."""
    out: list[str] = []
    for c in cols:
        name, n = c, 1
        while name in out or (n > 1 and name in cols):
            n += 1
            name = f"{c}_{n}"
        out.append(name)
    return out


def table(rows, cols=None, out_format="table"):
    """Prints a cursor, a list of sqlite3.Row (both read by position) or a list of dicts (read by name)."""
    if isinstance(rows, sqlite3.Cursor):
        cols = cols or [d[0] for d in rows.description]
    rows = list(rows)
    if cols is None:
        cols = list(rows[0].keys()) if rows else []
    values = [[r.get(c) for c in cols] if isinstance(r, dict) else list(r) for r in rows]
    cols = unique(cols)
    if out_format == "json":
        print(json.dumps([dict(zip(cols, v)) for v in values], indent=1, default=str))
        return
    if out_format == "csv":
        w = csv.writer(sys.stdout)
        w.writerow(cols)
        w.writerows(values)
        return
    if not rows:
        print("(no rows)")
        return
    cells = [[fmt(v) for v in row] for row in values]
    # `detail` lists a session's sets: cutting it would drop sets from the answer.
    limits = [None if c == "detail" else 40 for c in cols]
    cells = [[v if not limits[i] or len(v) <= limits[i] else v[:limits[i] - 1] + "…" for i, v in enumerate(x)] for x in cells]
    widths = [min(max(len(c), *(len(x[i]) for x in cells)), limits[i] or sys.maxsize) for i, c in enumerate(cols)]
    print("  ".join(c.ljust(widths[i]) for i, c in enumerate(cols)).rstrip())
    for x in cells:
        print("  ".join(v.ljust(widths[i]) for i, v in enumerate(x)).rstrip())


def heading(text):
    print(f"\n## {text}")


def today(db) -> date:
    tz = ZoneInfo(meta(db).get("timezone") or "UTC")
    return datetime.now(tz).date()


def meta(db) -> dict:
    return {r["key"]: r["value"] for r in db.execute("SELECT key, value FROM meta")}


def since(db, days: int) -> str:
    return (today(db) - timedelta(days=days - 1)).isoformat()


def ago(ms: str | None) -> str:
    if not ms:
        return "never"
    s = time.time() - int(ms) / 1000
    return f"{int(s // 60)} min ago" if s < 3600 else f"{s / 3600:.1f} h ago" if s < 172800 else f"{s / 86400:.0f} days ago"


def avg(vals):
    vals = [v for v in vals if v is not None]
    return sum(vals) / len(vals) if vals else None


def window(t: date, days: int, col: str) -> tuple[str, str, str]:
    """(first day of the previous period, first and last day of this one), like the app's healthSummary."""
    end = t - timedelta(days=1) if col in ONGOING else t
    return tuple((end - timedelta(days=d)).isoformat() for d in (2 * days - 1, days - 1, 0))


def change(cur, prev, decimals):
    if cur is None or prev is None:
        return "-"
    d = cur - prev
    if abs(d) < 0.5 * 10 ** -decimals:
        d = 0.0
    pct = f" ({d / prev * 100:+.0f}%)" if prev else ""
    return f"{d:+.{decimals}f}{pct}"


# ---------------- Commands ----------------

def cmd_fetch(args):
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    try:
        build(download(), CACHE)
    except Unreachable as e:
        die(str(e))
    args.offline = True
    cmd_status(args)


def cmd_status(args):
    db = ensure(args)
    m = meta(db)
    print(f"Local copy: {CACHE}")
    print(f"Phone last synced to cloud: {ago(m.get('last_sync_at'))} | copy fetched: {ago(m.get('exported_at'))}")
    print(f"Timezone: {m.get('timezone')} | display unit in app: {m.get('unit')} (all data here is kg) | weekly goal: {m.get('weekly_goal')} workouts")
    print(f"Today (local): {today(db)}")
    rows = []
    for t, col in [("workouts", "date"), ("sets", None), ("exercises", None), ("templates", None), ("measurements", "date"),
                   ("health_days", "date"), ("health_sessions", "date")]:
        n = db.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0]
        rng = db.execute(f"SELECT MIN({col}), MAX({col}) FROM {t}").fetchone() if col else (None, None)
        rows.append({"table": t, "rows": n, "first": rng[0], "last": rng[1]})
    heading("Row counts")
    table(rows)
    heading("Health metric coverage (days with a value)")
    total = db.execute("SELECT COUNT(*) FROM v_health").fetchone()[0]
    cov = []
    for label, col, _ in HEALTH_METRICS:
        n, first, last = db.execute(f"SELECT COUNT({col}), MIN(CASE WHEN {col} IS NOT NULL THEN date END), "
                                    f"MAX(CASE WHEN {col} IS NOT NULL THEN date END) FROM v_health").fetchone()
        cov.append({"metric": label, "days": f"{n}/{total}", "first": first, "last": last})
    n = db.execute("SELECT COUNT(hr_avg) || '/' || COUNT(*) FROM v_workouts").fetchone()[0]
    cov.append({"metric": "Workout heart rate", "days": n + " workouts", "first": None, "last": None})
    table(cov)


def cmd_query(args):
    db = ensure(args)
    sql = args.sql.strip().rstrip(";")
    if not sql.lower().startswith(("select", "with")):
        die("queries must start with SELECT or WITH (the copy is opened read-only, so nothing can change it anyway)")
    try:
        cur = db.execute(sql)
        rows = cur.fetchmany(args.limit + 1)
    except sqlite3.Error as e:
        hint = "the query took longer than %d s and was stopped" % QUERY_TIMEOUT_S if "interrupted" in str(e) else "run `schema` to see the columns"
        die(f"SQL error: {e}\nTip: {hint}.")
    more = len(rows) > args.limit
    table(rows[: args.limit], [d[0] for d in cur.description], args.format)
    if more and args.format == "table":
        print(f"… more rows; raise --limit (now {args.limit}) or narrow the query")


def cmd_schema(args):
    db = ensure(args)
    for kind in ("view", "table"):
        heading("Views (start here)" if kind == "view" else "Raw tables")
        for (name,) in db.execute(f"SELECT name FROM sqlite_master WHERE type = '{kind}' ORDER BY name"):
            cols = [r[1] for r in db.execute(f"PRAGMA table_info({name})")]
            print(f"{name}: {', '.join(cols)}")


def cmd_summary(args):
    db = ensure(args)
    n = args.days
    t = today(db)
    cur_from, prev_from = (t - timedelta(days=n - 1)).isoformat(), (t - timedelta(days=2 * n - 1)).isoformat()
    m = meta(db)
    print(f"Summary: last {n} days ({cur_from} to {t}) vs the {n} days before. Phone last synced {ago(m.get('last_sync_at'))}.")

    def training(a, b):
        return db.execute("""SELECT COUNT(*) AS workouts, COALESCE(SUM(duration_min), 0) AS minutes, COALESCE(SUM(working_sets), 0) AS sets,
                             COALESCE(SUM(volume_kg), 0) AS volume_kg, COALESCE(SUM(pr_sets), 0) AS pr_sets, AVG(hr_avg) AS hr_avg
                             FROM v_workouts WHERE date >= ? AND date < ?""", (a, b)).fetchone()
    c, p = training(cur_from, (t + timedelta(days=1)).isoformat()), training(prev_from, cur_from)
    heading("Training")
    table([{"metric": k, "now": fmt(c[k], 0 if k != "hr_avg" else 0) if c[k] is not None else "-",
            "before": fmt(p[k], 0) if p[k] is not None else "-", "change": change(c[k], p[k], 0)} for k in c.keys()])
    weeks = n / 7
    print(f"Workouts per week: {c['workouts'] / weeks:.1f} (goal {m.get('weekly_goal')})")
    heading("Health (daily averages; today is left out of steps, avg HR, kcal, distance and exercise minutes)")
    rows = []
    for label, col, dec in HEALTH_METRICS:
        before, first, end = window(t, n, col)
        a = db.execute(f"SELECT AVG({col}), COUNT({col}) FROM v_health WHERE date >= ? AND date <= ?", (first, end)).fetchone()
        b = db.execute(f"SELECT AVG({col}), COUNT({col}) FROM v_health WHERE date >= ? AND date < ?", (before, first)).fetchone()
        if a[1] or b[1]:
            rows.append({"metric": label, "now": fmt(a[0], dec), "days": a[1], "before": fmt(b[0], dec), "days_before": b[1],
                         "change": change(a[0], b[0], dec)})
    table(rows)
    heading("Body")
    body_rows(db, n)
    heading("Other apps' workouts")
    table(db.execute("""SELECT type_label, COUNT(*) AS sessions, SUM(duration_min) AS minutes FROM v_other_workouts
                        WHERE date >= ? GROUP BY type_label ORDER BY minutes DESC""", (cur_from,)))


def body_rows(db, days=None):
    rows = []
    for (kind,) in db.execute("SELECT DISTINCT kind FROM measurements ORDER BY kind"):
        hist = db.execute("SELECT date, value FROM v_measurements WHERE kind = ? ORDER BY date, time_local", (kind,)).fetchall()
        last = hist[-1]

        def at(d):
            before = [h for h in hist if h["date"] <= (date.fromisoformat(last["date"]) - timedelta(days=d)).isoformat()]
            return before[-1] if before else None

        def vs(d):
            # The reading compared with can be far older than d days, so it's named.
            old = at(d)
            return f"{change(last['value'], old['value'], 1)} since {old['date']}" if old else "-"
        unit = "kg" if kind == "WEIGHT" else "%" if kind == "BODY_FAT" else "cm"
        rows.append({"kind": kind, "latest": f"{fmt(last['value'])} {unit}", "on": last["date"], "readings": len(hist),
                     "vs_30d": vs(30), "vs_90d": vs(90)})
    table(rows)


def cmd_workouts(args):
    db = ensure(args)
    where, params = ("WHERE date >= ?", [since(db, args.days)]) if args.days else ("", [])
    table(db.execute(f"SELECT * FROM v_workouts {where} ORDER BY start_local DESC LIMIT ?", params + [args.limit]),
          out_format=args.format)


def cmd_workout(args):
    db = ensure(args)
    key = args.which
    if key == "latest":
        row = db.execute("SELECT * FROM v_workouts ORDER BY start_local DESC LIMIT 1").fetchone()
    elif re.fullmatch(r"-?\d+", key):   # rows added in the cloud have negative ids
        row = db.execute("SELECT * FROM v_workouts WHERE id = ?", (int(key),)).fetchone()
    else:
        found = db.execute("SELECT * FROM v_workouts WHERE date = ? ORDER BY start_local", (key,)).fetchall()
        if len(found) > 1:
            print(f"{len(found)} workouts on {key}; pick one by id:")
            table(found)
            sys.exit(2)
        row = found[0] if found else None
    if not row:
        die(f"no workout '{key}' (use an id, a YYYY-MM-DD date or 'latest')")
    print(f"# {row['name']} (id {row['id']}), {row['weekday']} {row['start_local']}, {row['duration_min']} min")
    print(f"Working sets {row['working_sets']}, volume {fmt(row['volume_kg'])} kg, PR sets {row['pr_sets']}, "
          f"heart rate avg {fmt(row['hr_avg'])} / max {fmt(row['hr_max'])} bpm")
    if row["notes"]:
        print(f"Notes: {row['notes']}")
    sets = db.execute("SELECT * FROM v_sets WHERE workout_id = ? ORDER BY exercise_index, set_index", (row["id"],)).fetchall()
    current = None
    for s in sets:
        if s["exercise_index"] != current:
            current = s["exercise_index"]
            print(f"\n{s['exercise']} ({s['tracking']})" + (f" on {s['machine']}" if s["machine"] else "") + (f"  note: {s['exercise_note']}" if s["exercise_note"] else ""))
        print("  " + describe_set(s))


def describe_set(s) -> str:
    parts = [f"{s['set_index'] + 1}."]
    if s["type"] != "NORMAL":
        parts.append(s["type"].lower())
    if s["plates"] is not None:
        parts.append(f"{fmt(s['plates'])} plates" + (f" ({fmt(s['weight_kg'])} kg)" if s["weight_kg"] is not None else ""))
    elif s["weight_kg"] is not None:
        parts.append(f"{fmt(s['weight_kg'])} kg")
    if s["reps"] is not None:
        parts.append(f"x {s['reps']}" + (f" ({s['straight_reps']} straight + rest-pause)" if s["straight_reps"] != s["reps"] else ""))
    if s["seconds"] is not None:
        parts.append(f"{s['seconds']} s")
    if s["distance_km"] is not None:
        parts.append(f"{fmt(s['distance_km'])} km")
    if s["rir"] is not None:
        parts.append(f"RIR {s['rir']}")
    if s["e1rm_plates"]:
        parts.append(f"e1RM {fmt(s['e1rm_plates'])} plates")
    elif s["e1rm_kg"]:
        parts.append(f"e1RM {fmt(s['e1rm_kg'])}")
    if s["goal"] is not None:
        parts.append(f"goal {s['goal']}" + (f" @ {fmt(s['goal_kg'])} kg" if s["goal_kg"] is not None else ""))
    if s["prs"]:
        parts.append(f"PR: {s['prs']}")
    return " ".join(parts)


def find_exercise(db, name: str):
    rows = db.execute("SELECT id, name, tracking, equipment FROM exercises WHERE name = ? COLLATE NOCASE", (name,)).fetchall()
    if not rows:
        rows = db.execute("SELECT id, name, tracking, equipment FROM exercises WHERE name LIKE ? ORDER BY name", (f"%{name}%",)).fetchall()
    if not rows:
        # Words in any order: "dumbbell bench press" finds "Bench Press (Dumbbell)"; an exact word set wins.
        words = set(re.findall(r"[a-z0-9]+", name.lower()))
        every = db.execute("SELECT id, name, tracking, equipment FROM exercises ORDER BY name").fetchall()
        rows = [r for r in every if words <= set(re.findall(r"[a-z0-9]+", r["name"].lower()))]
        exact = [r for r in rows if words == set(re.findall(r"[a-z0-9]+", r["name"].lower()))]
        rows = exact or rows
    used = {r[0] for r in db.execute("SELECT DISTINCT exercise_id FROM sets")}
    if len(rows) > 1:
        rows_used = [r for r in rows if r["id"] in used]
        rows = rows_used if len(rows_used) == 1 else rows
    if len(rows) != 1:
        print(f"'{name}' matches {len(rows)} exercises; rerun with one exact name:" if rows else f"no exercise matches '{name}'. Logged exercises:")
        table(rows or db.execute("SELECT e.name, COUNT(*) AS sets FROM sets s JOIN exercises e ON e.id = s.exercise_id GROUP BY e.id ORDER BY e.name"))
        sys.exit(2)
    return rows[0]


def cmd_exercise(args):
    db = ensure(args)
    ex = find_exercise(db, args.name)
    tr = ex["tracking"]
    # csv and json get one table of sessions, with a machine column, and no headings or bests.
    text = args.format == "table"
    say = print if text else lambda *_: None
    say(f"# {ex['name']} ({ex['equipment']}, tracked as {tr})")
    sessions = []
    # Plates on one machine compare with nothing else, so each machine gets its own table and bests.
    machines = db.execute("SELECT DISTINCT s.machine_id AS id, m.name, m.plate_kg FROM sets s LEFT JOIN machines m ON m.id = s.machine_id "
                          "WHERE s.exercise_id = ? AND s.machine_id IS NOT NULL ORDER BY m.name", (ex["id"],)).fetchall()
    in_kg = db.execute("SELECT 1 FROM sets WHERE exercise_id = ? AND machine_id IS NULL LIMIT 1", (ex["id"],)).fetchone()
    if in_kg or not machines:
        if machines:
            say("\n## In kg")
        sessions += [dict(r, machine=None) for r in exercise_table(db, ex, args, say)]
    for m in machines:
        weighs = f"one plate = {fmt(m['plate_kg'])} kg" if m["plate_kg"] is not None else "plate weight not known"
        name = m["name"] or "machine " + str(m["id"])
        say(f"\n## On {name}, in plates ({weighs})")
        sessions += [dict(r, machine=name) for r in plates_table(db, ex, m["id"], args, say)]
    if not text:
        table(sessions, list(dict.fromkeys(k for r in sessions for k in r)), args.format)


def plates_table(db, ex, machine_id, args, say) -> list:
    b = db.execute("""SELECT v.date, v.plates, v.reps, v.e1rm_plates FROM v_sets v JOIN sets s ON s.id = v.set_id
                      WHERE s.exercise_id = ? AND s.machine_id = ? AND v.type != 'WARMUP' AND v.e1rm_plates IS NOT NULL
                      ORDER BY v.e1rm_plates DESC LIMIT 1""", (ex["id"], machine_id)).fetchone()
    assisted = ex["equipment"] == "ASSISTED_BODYWEIGHT"
    if assisted:
        least = db.execute("""SELECT v.date, v.plates, v.reps FROM v_sets v JOIN sets s ON s.id = v.set_id
                              WHERE s.exercise_id = ? AND s.machine_id = ? AND v.type != 'WARMUP' AND v.reps > 0 AND v.plates IS NOT NULL
                              ORDER BY v.plates, v.reps DESC, v.date DESC LIMIT 1""", (ex["id"], machine_id)).fetchone()
        if least:
            say(f"Least assistance {fmt(least['plates'])} plates x {least['reps']} on {least['date']}")
    elif b:
        say(f"Best e1RM {fmt(b['e1rm_plates'])} plates ({fmt(b['plates'])} x {b['reps']}, on {b['date']})")
    tops = "MIN(plates) AS least_assist_plates" if assisted else "MAX(plates) AS top_plates, MAX(e1rm_plates) AS best_e1rm_plates"
    rows = db.execute(f"""SELECT date, workout_id, COUNT(*) AS sets, {tops}, SUM(reps) AS reps,
                        ROUND(SUM(volume_kg)) AS volume_kg, GROUP_CONCAT(printf('%g', plates) || 'x' || COALESCE(reps, 0), ' ') AS detail,
                        GROUP_CONCAT(prs, '; ') AS prs
                        FROM (SELECT v.* FROM v_sets v JOIN sets s ON s.id = v.set_id
                              WHERE s.exercise_id = ? AND s.machine_id = ? AND v.type != 'WARMUP' ORDER BY v.set_index)
                        GROUP BY workout_id ORDER BY date DESC LIMIT ?""", (ex["id"], machine_id, args.limit)).fetchall()
    if say is print:
        table(rows)
    return rows


def exercise_table(db, ex, args, say) -> list:
    tr = ex["tracking"]
    best = {"WEIGHT_REPS": "MAX(weight_kg) AS top_kg, MAX(e1rm_kg) AS best_e1rm, SUM(reps) AS reps, ROUND(SUM(volume_kg)) AS volume_kg",
            "REPS": "MAX(reps) AS best_reps, SUM(reps) AS reps",
            "DURATION": "MAX(seconds) AS best_s, SUM(seconds) AS total_s",
            "DISTANCE_DURATION": "MAX(distance_km) AS best_km, SUM(distance_km) AS total_km, SUM(seconds) AS total_s"}[tr]
    # Assisted weights are the help you got: the least is the best, and an e1RM of it means nothing.
    assisted = ex["equipment"] == "ASSISTED_BODYWEIGHT"
    if assisted and tr == "WEIGHT_REPS":
        best = "MIN(weight_kg) AS least_assist_kg, SUM(reps) AS reps"
    rows = db.execute(f"""SELECT date, workout_id, COUNT(*) AS sets, {best},
                          GROUP_CONCAT(CASE WHEN weight_kg IS NOT NULL THEN printf('%g', weight_kg) || 'x' ELSE '' END ||
                                       COALESCE(reps, seconds || 's' || COALESCE('/' || distance_km || 'km', ''), distance_km || 'km'), ' ') AS detail,
                          GROUP_CONCAT(prs, '; ') AS prs
                          FROM (SELECT * FROM v_sets WHERE exercise_id = ? AND machine IS NULL AND plates IS NULL AND type != 'WARMUP' ORDER BY set_index)
                          GROUP BY workout_id ORDER BY date DESC LIMIT ?""", (ex["id"], args.limit)).fetchall()
    if not rows:
        say("Never logged.")
        return rows
    if assisted and tr == "WEIGHT_REPS":
        least = db.execute("SELECT date, weight_kg, reps FROM v_sets WHERE exercise_id = ? AND plates IS NULL AND type != 'WARMUP' AND reps > 0 "
                           "AND weight_kg IS NOT NULL ORDER BY weight_kg, reps DESC, date DESC LIMIT 1", (ex["id"],)).fetchone()
        if least:
            say(f"Least assistance {fmt(least['weight_kg'])} kg x {least['reps']} on {least['date']}")
    elif tr == "WEIGHT_REPS":
        b = db.execute("SELECT date, weight_kg, reps, straight_reps, e1rm_kg FROM v_sets WHERE exercise_id = ? AND plates IS NULL AND type != 'WARMUP' "
                       "AND e1rm_kg IS NOT NULL ORDER BY e1rm_kg DESC LIMIT 1", (ex["id"],)).fetchone()
        h = db.execute("SELECT date, weight_kg, reps FROM v_sets WHERE exercise_id = ? AND plates IS NULL AND type != 'WARMUP' AND reps > 0 "
                       "ORDER BY weight_kg DESC, reps DESC LIMIT 1", (ex["id"],)).fetchone()
        if b:
            rp = f", {b['straight_reps']} straight + rest-pause" if b["straight_reps"] != b["reps"] else ""
            say(f"Best e1RM {fmt(b['e1rm_kg'])} kg ({fmt(b['weight_kg'])} x {b['reps']}{rp}, on {b['date']}); "
                  f"heaviest {fmt(h['weight_kg'])} kg x {h['reps']} on {h['date']}")
    say(f"Sessions (newest first, warm-ups excluded, last {args.limit}):")
    if say is print:
        table(rows)
    return rows


def cmd_exercises(args):
    db = ensure(args)
    where = "" if args.all else "WHERE n > 0"
    table(db.execute(f"""SELECT * FROM (SELECT e.id, e.name, e.body_part, e.tracking,
                         (SELECT COUNT(DISTINCT workout_id) FROM sets s WHERE s.exercise_id = e.id) AS n,
                         (SELECT COUNT(*) FROM sets s WHERE s.exercise_id = e.id) AS sets,
                         (SELECT MAX(date) FROM v_sets s WHERE s.exercise_id = e.id) AS last_done
                         FROM exercises e) {where} ORDER BY n DESC, name"""), out_format=args.format)


def cmd_prs(args):
    db = ensure(args)
    table(db.execute("""SELECT date, exercise, machine, plates, weight_kg, reps, seconds, distance_km, e1rm_kg, prs FROM v_sets
                        WHERE prs IS NOT NULL AND date >= ? ORDER BY date DESC, exercise_index, set_index""",
                     (since(db, args.days),)), out_format=args.format)


def cmd_weekly(args):
    db = ensure(args)
    t = today(db)
    start = t - timedelta(days=t.weekday()) - timedelta(weeks=args.weeks - 1)
    rows = []
    for i in range(args.weeks):
        a, b = (start + timedelta(weeks=i)).isoformat(), (start + timedelta(weeks=i + 1)).isoformat()
        w = db.execute("""SELECT COUNT(*), SUM(duration_min), SUM(working_sets), SUM(volume_kg), SUM(pr_sets)
                          FROM v_workouts WHERE date >= ? AND date < ?""", (a, b)).fetchone()
        # Today's steps are only part of a day (see ONGOING).
        h = db.execute("""SELECT AVG(CASE WHEN date < ? THEN steps END), AVG(sleep_h), AVG(resting_hr), AVG(hrv_ms)
                          FROM v_health WHERE date >= ? AND date < ?""", (t.isoformat(), a, b)).fetchone()
        o = db.execute("SELECT SUM(duration_min) FROM v_other_workouts WHERE date >= ? AND date < ?", (a, b)).fetchone()
        wt = db.execute("SELECT value FROM v_measurements WHERE kind = 'WEIGHT' AND date < ? ORDER BY date DESC, time_local DESC LIMIT 1",
                        (b,)).fetchone()
        rows.append({"week_of": a, "workouts": w[0], "minutes": w[1], "sets": w[2], "volume_kg": w[3], "prs": w[4],
                     "other_min": o[0], "steps": fmt(h[0], 0) if h[0] else None, "sleep_h": fmt(h[1], 1) if h[1] else None,
                     "rest_hr": fmt(h[2], 0) if h[2] else None, "hrv": fmt(h[3], 0) if h[3] else None,
                     "weight_kg": wt[0] if wt else None})
    table(rows, out_format=args.format)


def cmd_health(args):
    db = ensure(args)
    n = args.days
    t = today(db)
    cur_from, prev_from = (t - timedelta(days=n - 1)).isoformat(), (t - timedelta(days=2 * n - 1)).isoformat()
    daily = """SELECT date, weekday, steps, sleep_h, resting_hr, hr_avg, hr_max, hrv_ms, spo2, active_kcal, distance_km
               FROM v_health WHERE date >= ? ORDER BY date DESC"""
    # csv and json hold one table and nothing else: the days with --daily, else the averages.
    if args.daily and args.format != "table":
        table(db.execute(daily, (cur_from,)), out_format=args.format)
        return
    if args.format == "table":
        print(f"Health: last {n} days ({cur_from} to {t}) vs the {n} days before. Averages are over days that have a value; "
              "steps, avg HR, kcal, distance and exercise minutes end yesterday.")
    rows = []
    for label, col, dec in HEALTH_METRICS:
        before, first, end = window(t, n, col)
        a = db.execute(f"SELECT AVG({col}), COUNT({col}), MIN({col}), MAX({col}) FROM v_health WHERE date >= ? AND date <= ?",
                       (first, end)).fetchone()
        b = db.execute(f"SELECT AVG({col}) FROM v_health WHERE date >= ? AND date < ?", (before, first)).fetchone()
        last = db.execute(f"SELECT date, {col} FROM v_health WHERE {col} IS NOT NULL ORDER BY date DESC LIMIT 1").fetchone()
        rows.append({"metric": label, "avg": fmt(a[0], dec), "days": a[1], "min": fmt(a[2]), "max": fmt(a[3]),
                     "prev_avg": fmt(b[0], dec), "change": change(a[0], b[0], dec),
                     "latest": f"{fmt(last[1])} on {last[0]}" if last else "never"})
    table(rows, out_format=args.format)
    if args.daily:
        heading("Daily (newest first)")
        table(db.execute(daily, (cur_from,)))


def cmd_sleep(args):
    db = ensure(args)
    table(db.execute("""SELECT date AS woke_on, weekday, sleep_h, sleep_start, sleep_end, deep_min, light_min, rem_min, awake_min
                        FROM v_health WHERE sleep_h IS NOT NULL AND date >= ? ORDER BY date DESC""", (since(db, args.days),)),
          out_format=args.format)


STAGES = {"A": "awake", "R": "rem", "L": "light", "D": "deep"}


def cmd_night(args):
    """One night's sleep stages in order (health_days.sleep_stages: <code><start epoch s>+<length s>, comma-separated)."""
    db = ensure(args)
    day = args.date
    if day == "latest":
        row = db.execute("SELECT date FROM health_days WHERE sleep_stages IS NOT NULL ORDER BY date DESC LIMIT 1").fetchone()
        if not row:
            sys.exit("No night with sleep stages yet.")
        day = row[0]
    row = db.execute("SELECT sleep_stages FROM health_days WHERE date = ?", (day,)).fetchone()
    if not row or not row[0]:
        sys.exit(f"No sleep stages for the night that ended on {day}.")
    tz = ZoneInfo(meta(db).get("timezone") or "UTC")
    rows = []
    for part in row[0].split(","):
        try:
            start, length = (int(x) for x in part[1:].split("+"))
        except ValueError:
            continue
        rows.append({"stage": STAGES.get(part[:1], part[:1]), "start": local(start * 1000, tz).strftime("%H:%M"),
                     "end": local((start + length) * 1000, tz).strftime("%H:%M"), "minutes": round(length / 60)})
    if args.format == "table":
        print(f"Night ending {day} (stages in order, local time)")
    table(rows, out_format=args.format)


def cmd_body(args):
    db = ensure(args)
    if args.kind:
        table(db.execute("SELECT date, time_local, value, origin FROM v_measurements WHERE kind = ? ORDER BY date DESC, time_local DESC LIMIT ?",
                         (args.kind.upper(), args.limit)), out_format=args.format)
    else:
        body_rows(db)


# ---------------- Changing data ----------------

def api(method: str, path: str, body: dict | None = None) -> dict:
    """One call to the edit API with EDIT_TOKEN. Exits with the server's reason when it refuses."""
    s = secrets("EDIT_TOKEN")
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(f"{base_url(s)}{path}", data=data, method=method, headers={
        "Authorization": f"Bearer {s['EDIT_TOKEN']}", "User-Agent": "stronger-data-skill", "Content-Type": "application/json"})
    # An edit or undo that isn't a dry run: it can be stored even though the reply never arrives.
    changes = method == "POST" and not (body or {}).get("dry_run")
    unsure = "The change may have been saved: check `edits` before trying again."
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        text = e.read()[:2000].decode(errors="replace")
        try:
            reason = json.loads(text).get("error", text)
        except json.JSONDecodeError:
            reason = text
        if e.code == 404 and "not found" in reason:
            reason += " (is the Worker deployed with two-way sync? cd cloud && npm run deploy)"
        if changes and e.code >= 500:
            forget_copy()
            reason += f". {unsure}"
        die(f"HTTP {e.code}: {reason}", 3)
    # As in download(): OSError covers timeouts and dropped connections, HTTPException a reply cut short.
    except (OSError, http.client.HTTPException, json.JSONDecodeError) as e:
        why = f"could not reach the cloud: {getattr(e, 'reason', e)}"
        if changes:
            forget_copy()
            why = f"no reply from the cloud ({getattr(e, 'reason', e)}). {unsure}"
        die(why)


TIME_TEXT = re.compile(r"^\d{4}-\d{2}-\d{2}([ T]\d{2}:\d{2}(:\d{2})?)?$")


def to_ms(value, tz: ZoneInfo):
    """'YYYY-MM-DD HH:MM' (or just a date, meaning midnight) in the user's time zone, to epoch ms."""
    if isinstance(value, str) and TIME_TEXT.match(value):
        return int(datetime.fromisoformat(value.replace("T", " ")).replace(tzinfo=tz).timestamp() * 1000)
    return value


def times_to_ms(edit: dict, tz: ZoneInfo | None) -> dict:
    for rows in (edit.get("upserts") or {}).values():
        for row in rows if isinstance(rows, list) else []:
            for k in list(row) if isinstance(row, dict) else []:
                if k.endswith("_at"):
                    if tz is None and isinstance(row[k], str) and TIME_TEXT.match(row[k]):
                        die(f"can't convert {k} '{row[k]}': your time zone isn't known. Get a copy of the data first (`fetch`), or give epoch milliseconds")
                    row[k] = to_ms(row[k], tz)
    return edit


def user_tz() -> ZoneInfo | None:
    """The user's time zone, or None when there's no copy to read it from. Never guessed: it would shift saved times."""
    try:
        db = ensure(argparse.Namespace(offline=CACHE.exists()))
    except SystemExit:
        return None
    name = meta(db).get("timezone")
    return ZoneInfo(name) if name else None


def show_time(ms: int, tz: ZoneInfo | None) -> str:
    return f"{local(ms, tz or timezone.utc):%Y-%m-%d %H:%M}" + ("" if tz else " UTC")


def show_value(k: str, v, tz: ZoneInfo | None) -> str:
    if k.endswith("_at") and isinstance(v, int):
        return show_time(v, tz)
    return json.dumps(v, ensure_ascii=False) if isinstance(v, str) else fmt(v) if v is not None else "null"


def print_changes(changes: list, tz: ZoneInfo | None):
    if not changes:
        print("nothing to change (the rows already hold these values)")
        return
    for c in changes:
        where = f"{c['table']} {c['id']}"
        if c["action"] == "add":
            fields = ", ".join(f"{k}={show_value(k, v, tz)}" for k, v in c["after"].items() if k != "id" and v not in (None, "", "[]"))
            print(f"+ add {where}: {fields}")
        elif c["action"] == "delete":
            name = c["before"].get("name") or c["before"].get("kind") or ""
            print(f"- delete {where}{f' ({name})' if name else ''}")
        else:
            diff = ", ".join(f"{k}: {show_value(k, c['before'].get(k), tz)} -> {show_value(k, v, tz)}"
                             for k, v in c["after"].items() if c["before"].get(k) != v)
            print(f"~ change {where}: {diff}")


def read_edit(args) -> dict:
    if args.json:
        text = args.json
    elif args.file == "-":
        text = sys.stdin.read()
    elif args.file:
        text = Path(args.file).read_text()
    else:
        die("give the edit with --json '{...}' or --file path (- for stdin)")
    try:
        edit = json.loads(text)
    except json.JSONDecodeError as e:
        die(f"the edit isn't valid JSON: {e}")
    if not isinstance(edit, dict):
        die("the edit must be a JSON object with upserts and/or deletes")
    return edit


def forget_copy():
    """The local copy is out of date after an edit; the next read downloads a fresh one."""
    try:
        CACHE.unlink()
    except FileNotFoundError:
        pass


def cmd_edit(args):
    tz = user_tz()
    edit = times_to_ms(read_edit(args), tz)
    if args.note:
        edit["note"] = args.note
    edit["dry_run"] = not args.apply
    res = api("POST", "/api/edit", edit)
    print_changes(res.get("changes", []), tz)
    if not args.apply:
        print("\n(dry run: nothing changed. Run again with --apply to make these changes.)")
        return
    forget_copy()
    if res.get("edit_id"):
        print(f"\nSaved as edit {res['edit_id']}. The phone applies it on its next sync (opening the app syncs). Undo with: undo {res['edit_id']} --apply")


def cmd_undo(args):
    tz = user_tz()
    res = api("POST", "/api/undo", {"edit_id": args.edit_id, "force": args.force, "dry_run": not args.apply})
    print_changes(res.get("changes", []), tz)
    if not args.apply:
        print(f"\n(dry run: nothing changed. Run again with --apply to undo edit {args.edit_id}.)")
        return
    forget_copy()
    print(f"\nEdit {args.edit_id} undone (saved as edit {res.get('edit_id')}).")


def cmd_edits(args):
    tz = user_tz()
    if args.id is not None:
        e = api("GET", f"/api/edits?id={args.id}")["edit"]
        print(f"edit {e['id']} at {show_time(e['at'], tz)}: {e['note'] or '(no note)'}")
        if e.get("undone_by"):
            print(f"undone by edit {e['undone_by']}")
        print_changes(e["changes"], tz)
        return
    rows = api("GET", f"/api/edits?limit={args.limit}")["edits"]
    table([{"id": r["id"], "when": show_time(r["at"], tz), "rows": r["rows"], "note": r["note"],
            "undo_of": r["undo_of"], "undone_by": r["undone_by"]} for r in rows],
          ["id", "when", "rows", "note", "undo_of", "undone_by"])


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--refresh", action="store_true", help="download a fresh copy first")
    p.add_argument("--offline", action="store_true", help="use the local copy as it is")
    sub = p.add_subparsers(dest="cmd", required=True)

    def add(name, fn, help, fmt_opt=True):
        sp = sub.add_parser(name, help=help, description=help)
        sp.set_defaults(fn=fn)
        sp.add_argument("--refresh", action="store_true", default=argparse.SUPPRESS, help="download a fresh copy first")
        sp.add_argument("--offline", action="store_true", default=argparse.SUPPRESS, help="use the local copy as it is")
        if fmt_opt:
            sp.add_argument("--format", choices=["table", "csv", "json"], default="table")
        return sp

    add("fetch", cmd_fetch, "Download a fresh copy now, then print status.", False)
    add("status", cmd_status, "Freshness, row counts, date ranges and which health metrics have data.", False)
    add("summary", cmd_summary, "Training, health and body over the last N days vs the N before.", False).add_argument("--days", type=int, default=30)
    sp = add("workouts", cmd_workouts, "List workouts, newest first.")
    sp.add_argument("--days", type=int, help="only the last N days")
    sp.add_argument("--limit", type=int, default=30)
    add("workout", cmd_workout, "One workout set by set.", False).add_argument("which", help="id, YYYY-MM-DD, or 'latest'")
    sp = add("exercise", cmd_exercise, "One exercise's history per session, plus its bests.")
    sp.add_argument("name", help="exact or partial exercise name")
    sp.add_argument("--limit", type=int, default=30)
    add("exercises", cmd_exercises, "Exercises with how often and when they were last done.").add_argument(
        "--all", action="store_true", help="include never-logged exercises")
    add("prs", cmd_prs, "Personal-record sets in the last N days.").add_argument("--days", type=int, default=90)
    add("weekly", cmd_weekly, "Per-week training and health totals (weeks start Monday).").add_argument("--weeks", type=int, default=8)
    sp = add("health", cmd_health, "Health Connect averages over N days vs the N before; --daily lists every day.")
    sp.add_argument("--days", type=int, default=30)
    sp.add_argument("--daily", action="store_true")
    add("sleep", cmd_sleep, "Nights with sleep data (counted on the day you woke).").add_argument("--days", type=int, default=30)
    add("night", cmd_night, "One night's sleep-stage timeline: each stretch with its start, end and minutes.").add_argument(
        "date", nargs="?", default="latest", help="the day you woke up, YYYY-MM-DD, or 'latest'")
    sp = add("body", cmd_body, "Latest body measurements with 30/90-day change; --kind lists one kind's readings.")
    sp.add_argument("--kind", help="WEIGHT, BODY_FAT, WAIST, CHEST, SHOULDERS, ARMS, THIGHS, CALVES, HIPS, NECK")
    sp.add_argument("--limit", type=int, default=50)
    add("schema", cmd_schema, "Columns of every view and table, for writing queries.", False)
    sp = add("query", cmd_query, "Run a read-only SQL query on the local copy (SQLite).")
    sp.add_argument("sql")
    sp.add_argument("--limit", type=int, default=200)

    # No abbreviations (--app for --apply) and --dry-run excluding --apply: the permission rules that let dry runs
    # through without a prompt, and prompt for --apply, match the command's text.
    sp = sub.add_parser("edit", help="Add, change or delete rows in the cloud copy (dry run unless --apply).", allow_abbrev=False,
                        description="Add, change or delete rows in the cloud copy. Prints what would change; --apply makes the change.")
    sp.set_defaults(fn=cmd_edit)
    sp.add_argument("--json", help="the edit as JSON: {\"upserts\": {table: [rows]}, \"deletes\": {table: [ids]}}")
    sp.add_argument("--file", help="read the edit from a file, or - for stdin")
    sp.add_argument("--note", help="what the edit is for, kept in the edit log")
    mode = sp.add_mutually_exclusive_group()
    mode.add_argument("--apply", action="store_true", help="make the change (otherwise a dry run)")
    mode.add_argument("--dry-run", action="store_true", help="only show what would change (the default)")
    sp = sub.add_parser("undo", help="Put back what an edit changed (dry run unless --apply).", description="Put back what an edit changed.",
                        allow_abbrev=False)
    sp.set_defaults(fn=cmd_undo)
    sp.add_argument("edit_id", type=int)
    mode = sp.add_mutually_exclusive_group()
    mode.add_argument("--apply", action="store_true", help="undo it (otherwise a dry run)")
    mode.add_argument("--dry-run", action="store_true", help="only show what would change (the default)")
    sp.add_argument("--force", action="store_true", help="undo even rows that changed again since")
    sp = sub.add_parser("edits", help="Recent edits, newest first; --id N shows one in full.", description="Recent edits made through edit/undo.")
    sp.set_defaults(fn=cmd_edits)
    sp.add_argument("--id", type=int)
    sp.add_argument("--limit", type=int, default=20)

    args = p.parse_args()
    args.fn(args)


if __name__ == "__main__":
    try:
        main()
    except BrokenPipeError:
        pass
