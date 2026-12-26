"""Tests for stronger.py on made-up data, against a stand-in server on this machine.

    python3 .claude/skills/stronger-data/scripts/test_stronger.py
"""

import json
import os
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SCRIPT = Path(__file__).with_name("stronger.py")
TODAY = datetime.now(timezone.utc).date()


def ms(days_ago: int) -> int:
    return int((datetime.now(timezone.utc) - timedelta(days=days_ago)).timestamp() * 1000)


def day(days_ago: int) -> str:
    return (TODAY - timedelta(days=days_ago)).isoformat()


def sets(first_id, workout, exercise, rows):
    return [dict({"id": first_id + i, "workout_id": workout, "exercise_id": exercise, "exercise_index": exercise, "set_index": i,
                  "type": "NORMAL", "weight_kg": None, "reps": None, "seconds": None, "distance_km": None, "rir": None, "goal": None,
                  "goal_kg": None, "rest_seconds": None, "exercise_note": None, "pause_reps": "[]", "pr_mask": 0, "machine_id": None,
                  "plates": None, "progression_id": None}, **r) for i, r in enumerate(rows)]


def export() -> dict:
    workout = {"name": "Made up", "paused_ms": 0, "heart_rate_avg": None, "heart_rate_max": None, "notes": ""}
    health = {"steps": 1000, "sleep_minutes": 420, "sleep_start": None, "sleep_end": None, "sleep_deep_minutes": None,
              "sleep_light_minutes": None, "sleep_rem_minutes": None, "sleep_awake_minutes": None, "resting_heart_rate": 60,
              "heart_rate_min": None, "heart_rate_avg": None, "heart_rate_max": None, "hrv_ms": None, "spo2": None,
              "active_kcal": None, "distance_m": None, "exercise_minutes": None, "sleep_stages": None, "source": "test"}
    exercise = {"body_part": "OTHER", "equipment": "BARBELL", "tracking": "WEIGHT_REPS", "current_progression_id": None,
                "current_machine_id": None}
    return {
        "meta": {"timezone": "UTC"},
        # The cloud names every column, so tables without rows still have them.
        "columns": {"health_sessions": ["id", "started_at", "ended_at", "title", "type_label", "source"]},
        "tables": {
            "exercises": [dict(exercise, id=1, name="Assisted Pull Up", equipment="ASSISTED_BODYWEIGHT"),
                          dict(exercise, id=2, name="Plate Machine", equipment="MACHINE"),
                          dict(exercise, id=3, name="Run", tracking="DISTANCE_DURATION")],
            "machines": [{"id": 1, "name": "Gym one", "plate_kg": None, "is_archived": 0}],
            "workouts": [dict(workout, id=-1, started_at=ms(1), ended_at=ms(1) + 3_600_000)],
            "sets": sets(1, -1, 1, [{"weight_kg": 30, "reps": 8}]) + sets(10, -1, 2, [{"plates": 4, "reps": 8, "machine_id": 1}])
            + sets(20, -1, 3, [{"seconds": 1200, "distance_km": 5.0}] * 8),
            "measurements": [{"id": 1, "taken_at": ms(400), "kind": "WEIGHT", "value": 80.0, "hc_id": None},
                             {"id": 2, "taken_at": ms(0), "kind": "WEIGHT", "value": 78.0, "hc_id": None}],
            "health_days": [dict(health, date=day(0), steps=10, resting_heart_rate=50), dict(health, date=day(1))],
            "health_sessions": [],
            "templates": [],
        },
    }


class Server(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def reply(self, body):
        data = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self.reply(export() if self.path == "/api/export" else {"edits": []})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if body["dry_run"]:
            self.reply({"changes": []})
        elif "cut" in body.get("note", ""):
            # A reply that ends before its stated length.
            self.send_response(200)
            self.send_header("Content-Length", "100")
            self.end_headers()
            self.wfile.write(b'{"ch')
        # Otherwise: close without answering.


class StrongerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), Server)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.dir = tempfile.TemporaryDirectory()
        cls.cache = Path(cls.dir.name) / "stronger.db"
        cls.env = dict(os.environ, STRONGER_URL=f"http://127.0.0.1:{cls.server.server_port}", STRONGER_CACHE=str(cls.cache),
                       STRONGER_READ_TOKEN="made-up", STRONGER_WRITE_TOKEN="made-up")

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.dir.cleanup()

    def run_it(self, *args, code=0):
        r = subprocess.run([sys.executable, str(SCRIPT), *args], env=self.env, capture_output=True, text=True, timeout=60)
        self.assertEqual(code, r.returncode, r.stdout + r.stderr)
        return r.stdout + r.stderr

    def rows(self, *args):
        return json.loads(self.run_it(*args, "--format", "json"))

    def test_same_named_columns_all_show(self):
        sql = "SELECT w.name, e.name, 7 AS name_2 FROM workouts w, exercises e WHERE e.id = 3"
        self.assertEqual([{"name": "Made up", "name_3": "Run", "name_2": 7}], self.rows("query", sql))
        self.assertIn("name,name_3,name_2", self.run_it("query", sql, "--format", "csv"))
        self.assertRegex(self.run_it("query", sql), r"Made up\s+Run\s+7")

    def test_negative_workout_id(self):
        self.assertIn("(id -1)", self.run_it("workout", "-1"))

    def test_no_1rm_from_assistance_and_no_volume_from_unweighed_plates(self):
        got = self.rows("query", "SELECT e1rm_kg, volume_kg FROM v_sets WHERE exercise_id IN (1, 2) ORDER BY set_id")
        self.assertEqual([{"e1rm_kg": None, "volume_kg": None}] * 2, got)

    def test_indexes(self):
        self.run_it("status")
        with sqlite3.connect(self.cache) as db:
            # Used by the lookups, not just there: that depends on the columns' types.
            for col in ("workout_id", "exercise_id"):
                plan = db.execute(f"EXPLAIN QUERY PLAN SELECT (SELECT COUNT(*) FROM sets s WHERE s.{col} = w.id) FROM workouts w").fetchall()
                self.assertIn("SEARCH s USING", str(plan))

    def test_detail_is_whole_and_keeps_the_distance(self):
        self.assertEqual(8, self.run_it("exercise", "Run").count("1200s/5.0km"))

    def test_exercise_formats_hold_data_only(self):
        self.assertEqual("Gym one", self.rows("exercise", "Plate Machine")[0]["machine"])
        self.assertTrue(self.run_it("exercise", "Run", "--format", "csv").startswith("date,"))

    def test_health_leaves_today_out_of_ongoing_metrics_only(self):
        got = {r["metric"]: r for r in self.rows("health", "--days", "7")}
        self.assertEqual(("1000", 1), (got["Steps"]["avg"], got["Steps"]["days"]))
        self.assertEqual(("55", 2), (got["Resting HR"]["avg"], got["Resting HR"]["days"]))
        self.assertEqual(2, len(self.rows("health", "--daily")))

    def test_body_change_names_the_reading_compared_with(self):
        self.assertIn(f"since {day(400)}", self.run_it("body"))

    def test_summary(self):
        self.assertIn("## Training", self.run_it("summary"))

    def test_lost_reply_to_a_change(self):
        for note in ("cut", "dropped"):
            self.run_it("status")
            out = self.run_it("edit", "--json", "{}", "--note", note, "--apply", code=1)
            self.assertIn("may have been saved", out)
            self.assertFalse(self.cache.exists())

    def test_dry_run_cannot_apply(self):
        self.assertIn("dry run", self.run_it("edit", "--dry-run", "--json", "{}"))
        self.run_it("edit", "--dry-run", "--apply", "--json", "{}", code=2)
        self.run_it("edit", "--dry-run", "--app", "--json", "{}", code=2)
        self.run_it("undo", "--dry-run", "3", "--apply", code=2)


if __name__ == "__main__":
    unittest.main()
