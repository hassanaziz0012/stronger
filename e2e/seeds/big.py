"""About 300 workouts over two years, for the grand tour (test 19): four templates with sections,
a pool, a plank progression, weekly body weights and a waist measurement now and then."""

import random

START_DAYS_AGO = 726
WEEKS = 104
SEED = 20260101


def _q(x):
    """Round to the nearest 0.25 kg, or 2.5 kg for heavier bars."""
    return round(x * 4) / 4


def build(b):
    b.settings(unit="KG", weeklyGoal=5, defaultRestSeconds=90)

    b.template("Push", sections=["Chest", "Shoulders", "Triceps"], last_used_days_ago=3, exercises=[
        dict(name="Bench Press (Barbell)", sets=[(65, 8)] * 3, section="Chest", rep_min=5, rep_max=8),
        dict(name="Overhead Press (Barbell)", sets=[(35, 8)] * 3, section="Shoulders", rep_min=5, rep_max=8),
        dict(name="Lateral Raise (Dumbbell)", sets=[(8, 12)] * 3, section="Shoulders", superset=1),
        dict(name="Triceps Pushdown (Cable - Rope)", sets=[(20, 12)] * 3, section="Triceps", superset=1),
    ])
    b.template("Pull", sections=["Back", "Biceps"], last_used_days_ago=5, exercises=[
        dict(name="Deadlift (Barbell)", sets=[(100, 5)] * 3, section="Back"),
        dict(name="Lat Pulldown (Cable)", sets=[(45, 10)] * 3, section="Back"),
        dict(name="Seated Row (Cable)", sets=[(40, 10)] * 3, section="Back"),
        dict(name="Face Pull (Cable)", sets=[(15, 15)] * 3, section="Back"),
        dict(name="Bicep Curl (Dumbbell)", sets=[(10, 12)] * 3, section="Biceps"),
    ])
    b.template("Legs", sections=["Legs", "Core"], last_used_days_ago=1, exercises=[
        dict(name="Squat (Barbell)", sets=[(85, 5)] * 3, section="Legs"),
        dict(name="Romanian Deadlift (Barbell)", sets=[(70, 8)] * 3, section="Legs"),
        dict(name="Leg Press", sets=[(100, 10)] * 3, section="Legs"),
        dict(name="Standing Calf Raise (Machine)", sets=[(50, 12)] * 3, section="Legs"),
        dict(name="Plank", sets=[30, 30], section="Core"),
    ])
    b.template("Arms", sections=["Biceps", "Triceps"], exercises=[
        dict(name="Bicep Curl (Barbell)", sets=[(20, 10)] * 3, section="Biceps"),
        dict(name="Hammer Curl (Dumbbell)", sets=[(10, 12)] * 3, section="Biceps", superset=1),
        dict(name="Skullcrusher (Barbell)", sets=[(20, 10)] * 3, section="Triceps", superset=1),
        dict(name="Close Grip Bench Press (Barbell)", sets=[(40, 8)] * 3, section="Triceps"),
    ])
    b.template("Accessory Pool", pool=True, draw=3, exercises=[
        dict(name="Lat Pulldown (Cable)", sets=[(45, 10)] * 3),
        dict(name="Seated Row (Machine)", sets=[(40, 10)] * 3),
        dict(name="Triceps Pushdown (Cable - Rope)", sets=[(20, 12)] * 3),
        dict(name="Bicep Curl (Cable)", sets=[(20, 12)] * 3),
        dict(name="Lateral Raise (Machine)", sets=[(25, 12)] * 3),
        dict(name="Hip Abductor (Machine)", sets=[(50, 12)] * 3),
        dict(name="Seated Calf Raise (Machine)", sets=[(40, 15)] * 3),
        dict(name="Pallof Press (Cable)", sets=[(12.5, 12)] * 3),
    ])

    b.progression("Plank", steps=[("Knee plank", 20, 45), ("Full plank", 30, 90)], current="Full plank")

    rng = random.Random(SEED)
    for w in range(WEEKS):
        base = START_DAYS_AGO - 7 * w
        bench = _q(60 + 0.40 * w + rng.uniform(-2.5, 2.5))
        ohp = _q(30 + 0.25 * w + rng.uniform(-1.5, 1.5))
        dead = _q(90 + 0.75 * w + rng.uniform(-4, 4))
        squat = _q(75 + 0.65 * w + rng.uniform(-4, 4))
        reps = rng.choice([5, 6, 8, 8, 10, 12])
        plank_early = w < 20

        # Monday: Push
        b.workout("Push", base, hour=18, minutes=rng.choice([50, 55, 60, 65]), template="Push", exercises=[
            ("Bench Press (Barbell)", [dict(type="WARMUP", weight=40, reps=10),
                                       (bench, reps), (bench, reps), (bench, max(3, reps - 1))]),
            ("Overhead Press (Barbell)", [(ohp, 8), (ohp, 8), (ohp, rng.choice([6, 8, 8]))]),
            {"name": "Lateral Raise (Dumbbell)", "sets": [(8, 12), (8, 12), (8, 12)], "superset": 1},
            {"name": "Triceps Pushdown (Cable - Rope)", "sets": [(20, 12), (22.5, 12), (22.5, 12)], "superset": 1},
        ])
        # Wednesday: Pull
        b.workout("Pull", base - 2, hour=18, minutes=rng.choice([50, 55, 60, 65]), template="Pull", exercises=[
            ("Deadlift (Barbell)", [(dead, 5), (dead, 5), (dead, 5)]),
            ("Lat Pulldown (Cable)", [(_q(45 + 0.1 * w), 10), (_q(45 + 0.1 * w), 10), (_q(45 + 0.1 * w), 10)]),
            ("Seated Row (Cable)", [(_q(40 + 0.1 * w), 10), (_q(40 + 0.1 * w), 10), (_q(40 + 0.1 * w), 10)]),
            ("Face Pull (Cable)", [(15, 15), (15, 15), (17.5, 15)]),
            ("Bicep Curl (Dumbbell)", [(10 + w // 40 * 2.5, 12)] * 3),
        ])
        # Friday: Legs
        b.workout("Legs", base - 4, hour=18, minutes=rng.choice([55, 60, 65, 70]), template="Legs", exercises=[
            ("Squat (Barbell)", [dict(type="WARMUP", weight=60, reps=8),
                                 (squat, 5), (squat, 5), (squat, 5)]),
            ("Romanian Deadlift (Barbell)", [(_q(70 + 0.3 * w), 8), (_q(70 + 0.3 * w), 8), (_q(70 + 0.3 * w), 8)]),
            ("Leg Press", [(_q(100 + 0.6 * w), 10), (_q(100 + 0.6 * w), 10), (_q(100 + 0.6 * w), 10)]),
            ("Standing Calf Raise (Machine)", [(50 + w // 26 * 5, 12)] * 3),
            {"name": "Plank", "sets": [40, 40] if plank_early else [60, 60],
             "progression": "Knee plank" if plank_early else "Full plank"},
        ])
        # Every few weeks an extra Arms session on Saturday.
        if w % 13 == 1:
            b.workout("Arms", base - 5, hour=10, minutes=45, template="Arms", exercises=[
                ("Bicep Curl (Barbell)", [(20 + w // 40 * 2.5, 10)] * 3),
                {"name": "Hammer Curl (Dumbbell)", "sets": [(10, 12)] * 3, "superset": 1},
                {"name": "Skullcrusher (Barbell)", "sets": [(20 + w // 40 * 2.5, 10)] * 3, "superset": 1},
                ("Close Grip Bench Press (Barbell)", [(_q(40 + 0.15 * w), 8)] * 3),
            ])

    # Weekly weigh-ins, Sunday morning, plus a waist tape now and then.
    for w in range(WEEKS):
        days_ago = START_DAYS_AGO - 7 * w + 6
        if days_ago < 0:
            continue
        b.measurement(days_ago, weight_kg=round(88.0 - 0.035 * w + (w % 7 - 3) * 0.15, 1))
        if w % 8 == 0:
            b.measurement(days_ago, kind="WAIST", value=round(92.0 - 0.08 * w, 1), hour=7, minute=5)
