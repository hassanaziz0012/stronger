"""Bench Press with a rep range of 8-12, and last time was 3 x 12 at 60 kg, so it is ready to
progress: the next workout should suggest 62.5 kg x 8. Test 12."""


def build(b):
    bench = b._info("Bench Press (Barbell)")
    bench["repMin"] = 8
    bench["repMax"] = 12
    b.settings(unit="KG", defaultRestSeconds=0)
    b.workout("Bench day", 3, exercises=[("Bench Press (Barbell)", [(60, 12), (60, 12), (60, 12)])])
