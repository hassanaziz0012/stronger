"""Two bench sessions, the latest 100 kg x 5 x 2 sets three days ago (the one to beat)."""


def build(b):
    b.settings(unit="KG", defaultRestSeconds=120)
    b.workout("Bench day", 10, exercises=[("Bench Press (Barbell)", [(95, 5), (95, 5)])])
    b.workout("Bench day", 3, exercises=[("Bench Press (Barbell)", [(100, 5), (100, 5)])])
