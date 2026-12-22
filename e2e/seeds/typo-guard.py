"""Overhead press with a best of 20 kg x 8 (two sessions), so 225 kg is far beyond it and 22.5 kg is not."""


def build(b):
    b.settings(unit="KG", defaultRestSeconds=120)
    b.workout("Press day", 12, exercises=[("Overhead Press (Barbell)", [(17.5, 8)])])
    b.workout("Press day", 5, exercises=[("Overhead Press (Barbell)", [(20, 8)])])
