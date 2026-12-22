"""A pool of six exercises over five body parts, drawing three, and nothing else: no history.
For test 13 (pool workouts)."""


def build(b):
    b.settings(unit="KG", weeklyGoal=3, defaultRestSeconds=120)
    b.template("Mixed bag", pool=True, draw=3, exercises=[
        ("Bench Press (Barbell)", [(60, 8)]),
        ("Squat (Barbell)", [(80, 5)]),
        ("Lat Pulldown (Cable)", [(50, 10)]),
        ("Overhead Press (Barbell)", [(40, 8)]),
        ("Bicep Curl (Dumbbell)", [(12.5, 12)]),
        ("Leg Press", [(100, 10)]),
    ])
