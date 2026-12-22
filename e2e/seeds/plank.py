"""No history at all, countdown 0 and grace 0, so Plank has no goal and its timer starts the moment
it is tapped. Test 11."""


def build(b):
    b.settings(unit="KG", defaultRestSeconds=120, setCountdownSeconds=0, goalGraceSeconds=0)
