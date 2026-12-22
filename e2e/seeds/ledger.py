"""Test 06: a bench history with a typo in the middle. Oldest first: 100 kg, 225 kg (should have
been 22.5), 105 kg, then a light session today that the test deletes. Trophies are computed the way
the app does it, so the typo holds the weight record and the 105 kg workout has none."""


def build(b):
    b.settings(unit="KG", weeklyGoal=4)
    bench = "Bench Press (Barbell)"
    # Midday, so the day is the same in any time zone the emulator might use.
    b.workout("Bench day one", 30, hour=12, minutes=40, exercises=[(bench, [(100, 5)])])
    b.workout("Typo day", 20, hour=12, minutes=40, exercises=[(bench, [(225, 5)])])
    b.workout("Bench day three", 10, hour=12, minutes=40, exercises=[(bench, [(105, 5)])])
    b.workout("Light bench", 0, hour=12, minutes=30, exercises=[(bench, [(60, 10)])])
