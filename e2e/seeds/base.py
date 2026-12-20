"""About eight weeks of Push/Pull/Legs: three templates with sections, body weights, a plank
progression, all in kg. Ends with a 100 kg x 5 bench session three days ago."""

# One entry per Push, Pull and Legs session, oldest first.
PUSH_REPS = [8, 8, 7, 6, 6, 5, 5, 5, 5]
BENCH = [80.0, 82.5, 85.0, 87.5, 90.0, 92.5, 95.0, 97.5, 100.0]
OHP = [40.0, 42.5, 45.0, 45.0, 47.5, 47.5, 50.0, 50.0, 52.5]
SQUAT = [100.0, 105.0, 110.0, 110.0, 115.0, 120.0, 120.0, 125.0, 130.0]
DEADLIFT = [120.0, 125.0, 130.0, 135.0, 140.0, 140.0, 145.0, 150.0, 150.0]

WEEKLY_WEIGHT_KG = [83.2, 83.0, 82.8, 82.6, 82.4, 82.2, 82.0, 81.8, 81.6]


def build(b):
    b.settings(unit="KG", weeklyGoal=4, defaultRestSeconds=120)

    b.template("Push A", sections=["Chest", "Shoulders", "Triceps"], last_used_days_ago=3, exercises=[
        dict(name="Bench Press (Barbell)", sets=[(80, 8)] * 3, section="Chest", rep_min=5, rep_max=8),
        dict(name="Overhead Press (Barbell)", sets=[(40, 8)] * 3, section="Shoulders", rep_min=5, rep_max=8),
        dict(name="Lateral Raise (Dumbbell)", sets=[(10, 12)] * 3, section="Shoulders", superset=1),
        dict(name="Triceps Pushdown (Cable - Rope)", sets=[(25, 12)] * 3, section="Triceps", superset=1),
    ])
    b.template("Pull A", sections=["Back", "Biceps"], last_used_days_ago=5, exercises=[
        dict(name="Deadlift (Barbell)", sets=[(120, 5)] * 3, section="Back"),
        dict(name="Lat Pulldown (Cable)", sets=[(55, 10)] * 3, section="Back"),
        dict(name="Seated Row (Cable)", sets=[(50, 10)] * 3, section="Back"),
        dict(name="Bicep Curl (Dumbbell)", sets=[(12.5, 12)] * 3, section="Biceps"),
    ])
    b.template("Legs A", sections=["Legs", "Core"], last_used_days_ago=7, exercises=[
        dict(name="Squat (Barbell)", sets=[(100, 5)] * 3, section="Legs"),
        dict(name="Romanian Deadlift (Barbell)", sets=[(80, 8)] * 3, section="Legs"),
        dict(name="Leg Press", sets=[(120, 10)] * 3, section="Legs"),
        dict(name="Standing Calf Raise (Machine)", sets=[(60, 12)] * 3, section="Legs"),
        dict(name="Hanging Leg Raise", sets=[10, 10, 10], section="Core"),
    ])

    # Two steps of the plank: knee plank for the first four weeks, then full plank.
    b.progression("Plank", steps=[("Knee plank", 20, 45), ("Full plank", 30, 90)], current="Full plank")

    sessions = []
    for i, days_ago in enumerate(range(55, 2, -2)):
        sessions.append((days_ago, ["legs", "pull", "push"][i % 3]))

    pi = qi = li = 0
    for days_ago, kind in sessions:
        if kind == "push":
            bench, reps = BENCH[pi], PUSH_REPS[pi]
            ohp = OHP[pi]
            pi += 1
            b.workout("Push A", days_ago, template="Push A", exercises=[
                ("Bench Press (Barbell)", [dict(type="WARMUP", weight=40, reps=10),
                                           (bench, reps), (bench, reps), (bench, reps)]),
                ("Overhead Press (Barbell)", [(ohp, reps), (ohp, reps), (ohp, reps)]),
                {"name": "Lateral Raise (Dumbbell)", "sets": [(10, 12), (10, 12), (10, 12)], "superset": 1},
                {"name": "Triceps Pushdown (Cable - Rope)", "sets": [(25, 12), (25, 12), (27.5, 12)], "superset": 1},
            ])
        elif kind == "pull":
            dead, lat, row, curl = DEADLIFT[qi], 55 + qi * 2.5, 50 + qi * 2.5, 12.5 + (qi // 3) * 2.5
            qi += 1
            b.workout("Pull A", days_ago, template="Pull A", exercises=[
                ("Deadlift (Barbell)", [(dead, 5), (dead, 5), (dead, 5)]),
                ("Lat Pulldown (Cable)", [(lat, 10), (lat, 10), (lat, 10)]),
                ("Seated Row (Cable)", [(row, 10), (row, 10), (row, 10)]),
                ("Bicep Curl (Dumbbell)", [(curl, 12), (curl, 12), (curl, 10)]),
            ])
        else:
            squat, weekly_plank = SQUAT[li], li < 4
            li += 1
            b.workout("Legs A", days_ago, template="Legs A", exercises=[
                ("Squat (Barbell)", [dict(type="WARMUP", weight=60, reps=8),
                                     (squat, 5), (squat, 5), (squat, 5)]),
                ("Romanian Deadlift (Barbell)", [(80 + (squat - 100) * 0.5, 8)] * 3),
                ("Leg Press", [(120 + (squat - 100) * 0.5, 10)] * 3),
                ("Standing Calf Raise (Machine)", [(60, 12)] * 3),
                ("Hanging Leg Raise", [10, 10, 10]),
                {"name": "Plank", "sets": [45, 45] if weekly_plank else [60, 60],
                 "progression": "Knee plank" if weekly_plank else "Full plank"},
            ])

    # A weigh-in every Sunday morning, the newest this morning.
    for i, kg in enumerate(WEEKLY_WEIGHT_KG):
        b.measurement(56 - 7 * i, weight_kg=kg)
