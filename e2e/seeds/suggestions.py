"""Test 18: a steady Push/Pull rotation, and no legs for 11 days with six workouts since."""


def build(b):
    b.settings(unit="KG", weeklyGoal=4)
    b.template("Push A", exercises=[
        dict(name="Bench Press (Barbell)", sets=[(80, 8)] * 3),
        dict(name="Overhead Press (Barbell)", sets=[(40, 8)] * 3),
    ])
    b.template("Pull A", exercises=[
        dict(name="Deadlift (Barbell)", sets=[(120, 5)] * 3),
        dict(name="Lat Pulldown (Cable)", sets=[(55, 10)] * 3),
    ])
    b.template("Legs A", exercises=[
        dict(name="Squat (Barbell)", sets=[(100, 5)] * 3),
        dict(name="Leg Press", sets=[(120, 10)] * 3),
    ])

    def push(days_ago, n):
        b.workout("Push A", days_ago, hour=12, template="Push A", exercises=[
            ("Bench Press (Barbell)", [(80 + n, 8)] * 3),
            ("Overhead Press (Barbell)", [(40 + n, 8)] * 3),
        ])

    def pull(days_ago, n):
        b.workout("Pull A", days_ago, hour=12, template="Pull A", exercises=[
            ("Deadlift (Barbell)", [(120 + n, 5)] * 3),
            ("Lat Pulldown (Cable)", [(55 + n, 10)] * 3),
        ])

    def legs(days_ago, n):
        b.workout("Legs A", days_ago, hour=12, template="Legs A", exercises=[
            ("Squat (Barbell)", [(100 + n, 5)] * 3),
            ("Leg Press", [(120 + n, 10)] * 3),
        ])

    # Legs three times, the last one 11 days ago (the template drops out of the "last six").
    legs(17, 0)
    legs(14, 2.5)
    legs(11, 5)
    # Six workouts since, newest last: Push is the one done longest ago, so it is up next.
    for i, (days_ago, kind) in enumerate([(10, push), (8, pull), (6, push), (4, pull), (2, push), (1, pull)]):
        kind(days_ago, 2.5 * i)
