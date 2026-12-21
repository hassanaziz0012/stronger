"""A short default rest (30 s) and one Bench Press session three days ago (3 x 60 kg x 8), so a
blank set in today's workout has numbers to fill itself from when it is ticked from the lock screen.
Used by test 10."""


def build(b):
    b.settings(unit="KG", defaultRestSeconds=30, setCountdownSeconds=0, goalGraceSeconds=0)
    b.workout("Bench day", 3, exercises=[("Bench Press (Barbell)", [(60, 8), (60, 8), (60, 8)])])
