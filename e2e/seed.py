#!/usr/bin/env python3
"""Write a Stronger backup file (format version 3) that the app's own Restore button accepts.

    python3 e2e/seed.py <scenario> -o out.json

<scenario> is e2e/seeds/<scenario>.py, defining `def build(b):`. The Builder already holds the
app's complete default exercise library, parsed from SeedExercises.kt at run time. Standard
library only. Dates are relative to now, in local time; everything else is deterministic.

Record (trophy) flags are worked out the way the app does it (computePrMasks/recomputePrMasks in
data/SessionOps.kt): oldest workout first, per exercise and per progression step, and a first-ever
session earns none. Pass records= on a set to override.
"""

from __future__ import annotations

import argparse
import difflib
import importlib.util
import json
import re
import sys
from collections import defaultdict
from datetime import datetime, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED_KT = ROOT / "app/src/main/java/app/stronger/data/SeedExercises.kt"
SEEDS_DIR = Path(__file__).resolve().parent / "seeds"

BACKUP_VERSION = 3

BODY_PARTS = ["CHEST", "BACK", "SHOULDERS", "ARMS", "LEGS", "CORE", "FULL_BODY", "CARDIO", "OLYMPIC", "OTHER"]

# Equipment.tracking in data/Model.kt.
TRACKING = {
    "BARBELL": "WEIGHT_REPS",
    "DUMBBELL": "WEIGHT_REPS",
    "MACHINE": "WEIGHT_REPS",
    "CABLE": "WEIGHT_REPS",
    "KETTLEBELL": "WEIGHT_REPS",
    "BAND": "WEIGHT_REPS",
    "WEIGHTED_BODYWEIGHT": "WEIGHT_REPS",
    "ASSISTED_BODYWEIGHT": "WEIGHT_REPS",
    "REPS_ONLY": "REPS",
    "DURATION": "DURATION",
    "CARDIO": "DISTANCE_DURATION",
    "OTHER": "WEIGHT_REPS",
}

SET_TYPES = {"NORMAL": "NORMAL", "WARMUP": "WARMUP", "DROP": "DROP", "FAILURE": "FAILURE"}

# Pr in data/Model.kt.
PR_BITS = {"weight": 1, "one_rm": 2, "volume": 4, "reps": 8, "duration": 16, "distance": 32, "assist": 64}

# AppSettings in data/Settings.kt, with the values a default install has.
SETTINGS_DEFAULTS = {
    "unit": "KG",
    "defaultRestSeconds": 120,
    "timerVibrate": True,
    "timerSound": True,
    "setCountdownSeconds": 3,
    "goalGraceSeconds": 5,
    "keepScreenOn": True,
    "barWeightKg": 20.0,
    "plates": [25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25],
    "otherPlates": None,
    "weeklyGoal": 3,
    "healthConnect": False,
    "trackEffort": True,
    "deloadDismissedAt": 0,
    "recapDismissed": "",
    "healthSource": "",
    "balanceDismissed": "",
    "exerciseHints": {"bodyParts": {}, "equipment": {}},
}

_MEASURE_KINDS = ["WEIGHT", "BODY_FAT", "WAIST", "CHEST", "SHOULDERS", "ARMS", "THIGHS", "CALVES", "HIPS", "NECK"]


# ---------------------------------------------------------------- the app's library


def _seed_line(text: str):
    """`e("Bench Press (Barbell)", CHEST, BARBELL),` -> ("Bench Press (Barbell)", "CHEST", "BARBELL")."""
    m = re.match(
        r'^\s*e\("((?:[^"\\]|\\.)*)",\s*(?:BodyPart\.)?([A-Z_]+),\s*(?:Equipment\.)?([A-Z_]+)\),?\s*$', text
    )
    if not m:
        return None
    name, part, equipment = m.group(1).replace('\\"', '"'), m.group(2), m.group(3)
    if part not in BODY_PARTS:
        raise SystemExit(f"seed.py: unknown body part {part!r} in SeedExercises.kt")
    if equipment not in TRACKING:
        raise SystemExit(f"seed.py: unknown equipment {equipment!r} in SeedExercises.kt")
    return name, part, equipment


def load_library():
    """The app's built-in exercises, in SeedExercises.kt order, ids 1..N like seedIfNeeded gives them."""
    if not SEED_KT.exists():
        raise SystemExit(f"seed.py: cannot find {SEED_KT}")
    found = [row for row in (_seed_line(line) for line in SEED_KT.read_text(encoding="utf-8").splitlines()) if row]
    if len(found) < 50:
        raise SystemExit(f"seed.py: parsed only {len(found)} exercises from SeedExercises.kt (expected 50+); the file changed shape")
    return found


# ---------------------------------------------------------------- record rules (data/SessionOps.kt)


def _epley(kg: float, reps: int) -> float:
    if reps <= 0 or kg <= 0:
        return 0.0
    if reps == 1:
        return kg
    return kg * (1 + reps / 30.0)


def _straight(s):
    return max(0, (s.get("reps") or 0) - sum(s.get("pauseReps") or []))


def _working(sets):
    return [s for s in sets if s.get("type", "NORMAL") != "WARMUP"]


def _bests_of(sets):
    """bestsOf() in SessionOps.kt."""
    working = _working(sets)
    weights = [s.get("weightKg") or 0.0 for s in working if (s.get("reps") or 0) > 0]
    assists = [s["weightKg"] for s in working if (s.get("reps") or 0) > 0 and s.get("weightKg") is not None]
    return {
        "weight": max(weights, default=0.0),
        "assist": min(assists) if assists else None,
        "oneRm": max((_epley(s.get("weightKg") or 0.0, _straight(s)) for s in working), default=0.0),
        "volume": max(((s.get("weightKg") or 0.0) * (s.get("reps") or 0) for s in working), default=0.0),
        "reps": max((_straight(s) for s in working), default=0),
        "seconds": max((s.get("seconds") or 0 for s in working), default=0),
        "distance": max((s.get("distanceKm") or 0.0 for s in working), default=0.0),
    }


def _beats(value: float, best: float) -> bool:
    return value > best + 1e-9


def _masks_for(sets, tracking, previous, assisted):
    """computePrMasks() in SessionOps.kt: at most one set per record kind, the first best one."""
    masks = {}
    if previous is not None:
        candidates = _working(sets)

        def mark(bit, value, prev):
            best, bestv = None, None
            for s in candidates:
                v = value(s)
                if bestv is None or v > bestv:
                    best, bestv = s, v
            if best is not None and _beats(bestv, prev):
                masks[id(best)] = masks.get(id(best), 0) | bit

        if tracking == "WEIGHT_REPS" and assisted:
            least, least_kg = None, None
            for s in candidates:
                if (s.get("reps") or 0) > 0 and s.get("weightKg") is not None:
                    if least_kg is None or s["weightKg"] < least_kg:
                        least, least_kg = s, s["weightKg"]
            if least is not None and (previous["assist"] is None or _beats(previous["assist"], least_kg)):
                masks[id(least)] = masks.get(id(least), 0) | PR_BITS["assist"]
            mark(PR_BITS["reps"], lambda s: float(_straight(s)), float(previous["reps"]))
        elif tracking == "WEIGHT_REPS":
            mark(PR_BITS["weight"], lambda s: (s.get("weightKg") or 0.0) if (s.get("reps") or 0) > 0 else 0.0, previous["weight"])
            mark(PR_BITS["one_rm"], lambda s: _epley(s.get("weightKg") or 0.0, _straight(s)), previous["oneRm"])
            mark(PR_BITS["volume"], lambda s: (s.get("weightKg") or 0.0) * (s.get("reps") or 0), previous["volume"])
        elif tracking == "REPS":
            mark(PR_BITS["reps"], lambda s: float(_straight(s)), float(previous["reps"]))
        elif tracking == "DURATION":
            mark(PR_BITS["duration"], lambda s: float(s.get("seconds") or 0), float(previous["seconds"]))
        elif tracking == "DISTANCE_DURATION":
            mark(PR_BITS["distance"], lambda s: s.get("distanceKm") or 0.0, previous["distance"])
    return [masks.get(id(s), 0) for s in sets]


# ---------------------------------------------------------------- builder


def _clean(d):
    """Drops empty values, as the app's exporter does (AppJson: encodeDefaults = false)."""
    return {k: v for k, v in d.items() if v is not None and v != "" and v != [] and v is not False}


class Builder:
    """One backup in the making. Every method returns the id it created, for cross-references."""

    def __init__(self, now=None, library=None):
        self.now = now or datetime.now()
        self._exercises = []
        self._by_name = {}
        self._settings = {}
        self._workouts = []  # (id, startedAt, name, note, endedAt, templateId)
        self._sets = []
        self._templates = []
        self._measurements = []
        self._progressions = []
        self._counters = defaultdict(int)
        for name, part, equipment in library if library is not None else load_library():
            self._add(name, part, equipment)

    # -- library --
    def _add(self, name, body_part, equipment, **extra):
        if name.lower() in self._by_name:
            raise ValueError(f"exercise {name!r} is already in the library")
        self._counters["exercise"] += 1
        eid = self._counters["exercise"]
        row = {"id": eid, "name": name, "bodyPart": body_part, "equipment": equipment}
        row.update(_clean(extra))
        self._exercises.append(row)
        self._by_name[name.lower()] = row
        return eid

    def _info(self, name):
        row = self._by_name.get(name.lower()) if isinstance(name, str) else None
        if row is not None:
            return row
        close = difflib.get_close_matches(str(name), [r["name"] for r in self._exercises], n=5, cutoff=0.4)
        hint = f" Close matches: {', '.join(close)}." if close else ""
        raise ValueError(f"unknown exercise {name!r}.{hint}")

    def exercise(self, name):
        """Id of an exercise in the library. Example: bench = b.exercise("Bench Press (Barbell)")"""
        return self._info(name)["id"]

    def add_exercise(self, name, body_part="OTHER", equipment="BARBELL", notes=None, rest=None,
                     rep_min=None, rep_max=None, increment=None, focus=None):
        """A custom exercise, like the app's "Create exercise".

        Example: b.add_exercise("Cable Zebra Fly", body_part="CHEST", equipment="CABLE")
        """
        part = str(body_part).upper().replace(" ", "_")
        equip = str(equipment).upper().replace(" ", "_")
        if part not in BODY_PARTS:
            raise ValueError(f"unknown body_part {body_part!r}; one of {', '.join(BODY_PARTS)}")
        if equip not in TRACKING:
            raise ValueError(f"unknown equipment {equipment!r}; one of {', '.join(TRACKING)}")
        return self._add(name, part, equip, isCustom=True, notes=notes, restSeconds=rest,
                         repMin=rep_min, repMax=rep_max, incrementKg=increment, focusMetrics=focus)

    # -- settings --
    def settings(self, **overrides):
        """Override AppSettings fields; an unknown key raises.

        Example: b.settings(unit="LB", weeklyGoal=4)
        """
        for key, value in overrides.items():
            if key not in SETTINGS_DEFAULTS:
                close = difflib.get_close_matches(key, list(SETTINGS_DEFAULTS), n=3, cutoff=0.4)
                hint = f" Did you mean {', '.join(close)}?" if close else ""
                raise ValueError(f"unknown setting {key!r}.{hint}")
            if key == "unit":
                value = {"kg": "KG", "kgs": "KG", "lb": "LB", "lbs": "LB", "pounds": "LB"}.get(str(value).lower(), str(value).upper())
                if value not in ("KG", "LB"):
                    raise ValueError(f"unit must be KG or LB, not {value!r}")
            self._settings[key] = value
        return self

    # -- templates --
    def _template_ref(self, ref):
        if isinstance(ref, int):
            if not any(t["id"] == ref for t in self._templates):
                raise ValueError(f"no template with id {ref}")
            return ref
        for t in self._templates:
            if t["name"].lower() == str(ref).lower():
                return t["id"]
        close = difflib.get_close_matches(str(ref), [t["name"] for t in self._templates], n=3, cutoff=0.4)
        raise ValueError(f"unknown template {ref!r}. Close matches: {', '.join(close) if close else 'none'}")

    def template(self, name, exercises=(), sections=(), pool=False, draw=None, notes=None,
                 position=None, last_used_days_ago=None):
        """A routine, saved the way the template editor saves it. Returns its id.

        Each exercise is ("Name", 3) for three blank sets, ("Name", [(100, 5), (100, 5)]) for
        targets, or dict(name=..., sets=..., section=..., note=..., rest=..., superset=1,
        rep_min=5, rep_max=8, increment=2.5). `sections` is a list of names; a template with
        sections needs each exercise to name one. pool=True makes it a pool drawing `draw`.

        Example: b.template("Push A", sections=["Chest", "Triceps"],
                            exercises=[dict(name="Bench Press (Barbell)", sets=[(80, 8), (80, 8)],
                                            section="Chest", rep_min=5, rep_max=8)])
        """
        self._counters["template"] += 1
        tid = self._counters["template"]
        section_keys = {str(s): 1000 + i for i, s in enumerate(sections)}
        entries = [self._template_exercise(e, section_keys, name) for e in exercises]
        if pool:
            entries = [dict(e, supersetId=None, sectionKey=None, sectionName=None) for e in entries]
        else:
            entries = [e for e in entries if e.get("sectionKey") is None] + [
                e for key in section_keys.values() for e in entries if e.get("sectionKey") == key
            ]
        row = {
            "id": tid,
            "name": name,
            "notes": notes,
            "exercisesJson": json.dumps(entries, separators=(",", ":")),
            "createdAt": self._ts(90, 8, 0),
            "lastUsedAt": None if last_used_days_ago is None else self._ts(last_used_days_ago, 19, 0),
            "position": self._counters["template"] - 1 if position is None else position,
            "isPool": True if pool else None,
            "poolDraw": draw,
        }
        self._templates.append(_clean(row))
        return tid

    def _template_exercise(self, entry, section_keys, template_name):
        spec = self._exercise_entry(entry, template_name)
        info = self._info(spec["name"])
        for key, field in (("rep_min", "repMin"), ("rep_max", "repMax"), ("increment", "incrementKg")):
            if spec.get(key) is not None:
                info[field] = spec[key]
        section = spec.get("section")
        if section is not None and str(section) not in section_keys:
            raise ValueError(f"template {template_name!r} has no section {section!r}")
        sets = spec["sets"]
        rows = []
        if isinstance(sets, int):
            for _ in range(sets):
                self._counters["key"] += 1
                rows.append({"key": self._counters["key"]})
        else:
            for item in sets:
                parsed = self._set_spec(item, info, f"{template_name}/{spec['name']}")
                row = {"key": self._next_key(), "type": parsed.get("type")}
                row.update({k: parsed[k] for k in ("weightKg", "reps", "seconds", "distanceKm", "goal", "goalKg") if k in parsed})
                rows.append(_clean(row))
        return _clean({
            "key": self._next_key(),
            "exerciseId": info["id"],
            "note": spec.get("note"),
            "restSeconds": spec.get("rest"),
            "supersetId": spec.get("superset"),
            "sets": rows,
            "sectionKey": section_keys.get(str(section)),
            "sectionName": str(section) if section is not None else None,
        })

    # -- workouts --
    def workout(self, name, days_ago, hour=18, minutes=60, exercises=(), template=None, note=None):
        """A finished workout, `days_ago` days back at `hour`, lasting `minutes`. Returns its id.

        Sets are (kg, reps) for weighted lifts, an int for reps-only (reps) or duration (seconds),
        or dict(weight=, reps=, seconds=, distance=, type=, records=, rir=, goal=, goal_kg=,
        pause_reps=). An exercise is ("Name", [...]) or dict(name=, sets=, note=, rest=,
        superset=1, progression="Step name"). records= overrides the computed flags, as an int
        mask or a list from weight, one_rm, volume, reps, duration, distance, assist.

        Example: b.workout("Push", days_ago=3, exercises=[
                     ("Bench Press (Barbell)", [dict(type="WARMUP", weight=40, reps=10), (100, 5)])])
        """
        self._counters["workout"] += 1
        wid = self._counters["workout"]
        started = self._ts(days_ago, hour, 0)
        self._workouts.append({"id": wid, "startedAt": started, "endedAt": started + int(minutes) * 60_000,
                               "name": name, "notes": note,
                               "templateId": None if template is None else self._template_ref(template)})
        for ex_index, entry in enumerate(exercises):
            spec = self._exercise_entry(entry, name)
            info = self._info(spec["name"])
            step = self._step_for(spec, info)
            for set_index, item in enumerate(spec["sets"]):
                parsed = self._set_spec(item, info, f"{name}/{spec['name']}")
                self._counters["set"] += 1
                row = {
                    "id": self._counters["set"],
                    "workoutId": wid,
                    "exerciseId": info["id"],
                    "exerciseIndex": ex_index,
                    "setIndex": set_index,
                    "type": parsed.get("type", "NORMAL"),
                    "supersetId": spec.get("superset"),
                    "exerciseNote": spec.get("note") or None,
                    "restSeconds": spec.get("rest"),
                    "progressionId": step,
                }
                row.update({k: v for k, v in parsed.items() if k != "type"})
                self._sets.append(row)
        return wid

    def _step_for(self, spec, info):
        """The progression step the exercise is done at: the named one, else the current step."""
        wanted = spec.get("progression")
        steps = [p for p in self._progressions if p["exerciseId"] == info["id"]]
        if wanted is None:
            return info.get("currentProgressionId")
        for p in steps:
            if p["name"].lower() == str(wanted).lower():
                return p["id"]
        raise ValueError(f"exercise {info['name']!r} has no progression step {wanted!r}")

    # -- progressions --
    def progression(self, exercise, steps, current=None):
        """Ordered steps for an exercise, easiest first. Returns their ids.

        A step is ("Name", start, advance) or dict(name=, start=, advance=, notes=). `current` is
        the step you're on now: an index (default 0) or a name; sets logged without a per-workout
        `progression` are recorded at that step.

        Example: b.progression("Plank", steps=[("Knee plank", 20, 45), ("Full plank", 30, 90)])
        """
        info = self._info(exercise)
        ids = []
        for i, step in enumerate(steps):
            if isinstance(step, dict):
                spec = dict(step)
            else:
                name, start, advance = (list(step) + [None, None])[:3]
                spec = {"name": name, "start": start, "advance": advance}
            if not spec.get("name"):
                raise ValueError(f"progression step {i} of {info['name']!r} needs a name")
            self._counters["progression"] += 1
            pid = self._counters["progression"]
            self._progressions.append(_clean({
                "id": pid, "exerciseId": info["id"], "position": i, "name": spec["name"],
                "notes": spec.get("notes"), "startGoal": spec.get("start"), "advanceGoal": spec.get("advance"),
            }))
            ids.append(pid)
        if not ids:
            raise ValueError(f"progression for {info['name']!r} needs at least one step")
        if current is None:
            info["currentProgressionId"] = ids[0]
        elif isinstance(current, int):
            info["currentProgressionId"] = ids[current]
        else:
            match = [pid for pid, step in zip(ids, steps) if str(step[0] if not isinstance(step, dict) else step["name"]).lower() == str(current).lower()]
            if not match:
                raise ValueError(f"{info['name']!r} has no step {current!r}")
            info["currentProgressionId"] = match[0]
        return ids

    # -- measurements --
    def measurement(self, days_ago, weight_kg=None, kind=None, value=None, hour=7, minute=0):
        """A body measurement. Example: b.measurement(3, weight_kg=82.4)"""
        if weight_kg is not None:
            kind, value = "WEIGHT", weight_kg
        if kind is None or value is None:
            raise ValueError("measurement needs weight_kg, or both kind and value")
        kind = str(kind).upper()
        if kind not in _MEASURE_KINDS:
            raise ValueError(f"unknown measurement kind {kind!r}; one of {', '.join(_MEASURE_KINDS)}")
        self._counters["measurement"] += 1
        self._measurements.append({"id": self._counters["measurement"], "kind": kind,
                                   "takenAt": self._ts(days_ago, hour, minute), "value": float(value)})

    # -- internals --
    def _next_key(self):
        self._counters["key"] += 1
        return self._counters["key"]

    def _ts(self, days_ago, hour=0, minute=0):
        day = (self.now - timedelta(days=days_ago)).replace(hour=hour, minute=minute, second=0, microsecond=0)
        return int(day.timestamp() * 1000)

    def _exercise_entry(self, entry, where):
        if isinstance(entry, str):
            raise ValueError(f"{where}: an exercise needs sets, e.g. (\"{entry}\", [(100, 5)])")
        if isinstance(entry, (tuple, list)):
            if len(entry) != 2:
                raise ValueError(f"{where}: an exercise is (name, sets), not {entry!r}")
            return {"name": entry[0], "sets": entry[1]}
        if isinstance(entry, dict):
            spec = dict(entry)
            if "name" not in spec:
                raise ValueError(f"{where}: an exercise dict needs a name")
            spec.setdefault("sets", 1)
            return spec
        raise ValueError(f"{where}: cannot read exercise {entry!r}")

    def _set_spec(self, item, info, where):
        tracking = TRACKING[info["equipment"]]
        if isinstance(item, dict):
            spec = {}
            for key, value in item.items():
                if key in ("weight", "weight_kg", "kg"):
                    spec["weightKg"] = float(value)
                elif key == "reps":
                    spec["reps"] = int(value)
                elif key in ("seconds", "time"):
                    spec["seconds"] = int(value)
                elif key in ("distance", "distance_km", "km"):
                    spec["distanceKm"] = float(value)
                elif key == "type":
                    name = str(value).upper().replace(" ", "_").replace("-", "_")
                    if name not in SET_TYPES:
                        raise ValueError(f"{where}: unknown set type {value!r}; one of {', '.join(SET_TYPES)}")
                    spec["type"] = name
                elif key == "records":
                    spec["prMask"] = _record_mask(value, where)
                    spec["_fixed"] = True
                elif key in ("rir", "goal", "goal_kg", "pause_reps"):
                    spec[{"rir": "rir", "goal": "goal", "goal_kg": "goalKg", "pause_reps": "pauseReps"}[key]] = value
                else:
                    raise ValueError(f"{where}: unknown set key {key!r}")
            return spec
        if isinstance(item, bool):
            raise ValueError(f"{where}: cannot read set {item!r}")
        if isinstance(item, (int, float)):
            if tracking == "DURATION":
                return {"seconds": int(item)}
            if tracking == "REPS":
                return {"reps": int(item)}
            raise ValueError(f"{where}: a {tracking} set is (kg, reps), not {item!r}")
        if isinstance(item, (tuple, list)) and len(item) == 2:
            if tracking == "WEIGHT_REPS":
                return {"weightKg": float(item[0]), "reps": int(item[1])}
            if tracking == "DISTANCE_DURATION":
                return {"distanceKm": float(item[0]), "seconds": int(item[1])}
            raise ValueError(f"{where}: a {tracking} set is an int or a dict, not {item!r}")
        raise ValueError(f"{where}: cannot read set {item!r}")

    def _records(self):
        """Flags per set, chronologically, per exercise and step (recomputePrMasks in SessionOps.kt)."""
        workout_at = {w["id"]: w["startedAt"] for w in self._workouts}
        groups = defaultdict(lambda: defaultdict(list))
        for row in self._sets:
            groups[(row["exerciseId"], row.get("progressionId"))][row["workoutId"]].append(row)
        for (exercise_id, _step), per_workout in groups.items():
            info = self._exercises[exercise_id - 1]
            tracking = TRACKING[info["equipment"]]
            assisted = info["equipment"] == "ASSISTED_BODYWEIGHT"
            history = []
            for wid in sorted(per_workout, key=lambda w: (workout_at[w], w)):
                previous = _bests_of(history) if history else None
                by_index = defaultdict(list)
                for row in per_workout[wid]:
                    by_index[row["exerciseIndex"]].append(row)
                for index in sorted(by_index):
                    rows = sorted(by_index[index], key=lambda r: r["setIndex"])
                    for row, mask in zip(rows, _masks_for(rows, tracking, previous, assisted)):
                        if not row.get("_fixed"):
                            row["prMask"] = mask
                history.extend(per_workout[wid])

    def build(self):
        self._records()
        sets = []
        for row in self._sets:
            sets.append(_clean({k: v for k, v in row.items() if not k.startswith("_")}))
        return {
            "version": BACKUP_VERSION,
            "exportedAt": int(self.now.timestamp() * 1000),
            "settings": _clean(dict(self._settings)),
            "exercises": self._exercises,
            "workouts": [_clean(w) for w in self._workouts],
            "sets": sets,
            "templates": self._templates,
            "measurements": self._measurements,
            "progressions": self._progressions,
        }

    def write(self, path):
        data = self.build()
        out = Path(path)
        if str(path) != "-":
            out.parent.mkdir(parents=True, exist_ok=True)
        text = json.dumps(data, indent=1)
        if str(path) == "-":
            sys.stdout.write(text + "\n")
        else:
            out.write_text(text + "\n", encoding="utf-8")
        return data


def _record_mask(value, where):
    if isinstance(value, int) and not isinstance(value, bool):
        return value
    if isinstance(value, (list, tuple, set)):
        mask = 0
        for name in value:
            key = str(name).lower().replace(" ", "_")
            if key not in PR_BITS:
                raise ValueError(f"{where}: unknown record {name!r}; one of {', '.join(PR_BITS)}")
            mask |= PR_BITS[key]
        return mask
    if value is False or value is None:
        return 0
    raise ValueError(f"{where}: records is an int mask or a list of names, not {value!r}")


def load_scenario(name):
    path = SEEDS_DIR / f"{name}.py"
    if not path.exists():
        raise SystemExit(f"seed.py: no scenario {path}")
    spec = importlib.util.spec_from_file_location(f"stronger_seed_{name}", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    if not hasattr(module, "build"):
        raise SystemExit(f"seed.py: {path} has no def build(b)")
    return module


def main(argv=None):
    parser = argparse.ArgumentParser(description="Write a Stronger backup file (format 3) for the e2e tests.")
    parser.add_argument("scenario", help="a file in e2e/seeds/, without .py")
    parser.add_argument("-o", "--out", default="-", help="output file (default: stdout)")
    parser.add_argument("--now", help="treat this local time (YYYY-MM-DDTHH:MM) as now, for a fixed date")
    args = parser.parse_args(argv)

    now = datetime.fromisoformat(args.now) if args.now else datetime.now()
    builder = Builder(now=now)
    load_scenario(args.scenario).build(builder)
    data = builder.write(args.out)
    if args.out != "-":
        stamps = sorted(w["startedAt"] for w in data["workouts"])
        span = ""
        if stamps:
            first = datetime.fromtimestamp(stamps[0] / 1000).date()
            last = datetime.fromtimestamp(stamps[-1] / 1000).date()
            span = f", {first} to {last}"
        print(
            f"{args.out}: {len(data['exercises'])} exercises, {len(data['workouts'])} workouts{span}, "
            f"{len(data['sets'])} sets, {len(data['templates'])} templates, "
            f"{len(data['progressions'])} progression steps, {len(data['measurements'])} measurements, "
            f"{sum(1 for s in data['sets'] if s.get('prMask'))} record sets",
            file=sys.stderr,
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
