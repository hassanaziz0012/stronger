"""One earlier bench session (60 kg x 5, three days ago) and nothing else, for the cloud tests
(9, 20, 25). It gives the workout a test logs afterwards something to beat, so it earns trophies,
and it keeps the first upload small."""


def build(b):
    b.settings(unit="KG")
    b.workout("Earlier bench", 3, exercises=[("Bench Press (Barbell)", [(60, 5)])])
