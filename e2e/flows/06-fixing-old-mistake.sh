# Test 06 needs today's calendar text: how many days of this month have a workout, before and
# after "Light bench" (today) is deleted. The seed (e2e/seeds/ledger.py) puts workouts 30, 20, 10
# and 0 days ago, so which of them fall in this month depends on the date.
read -r DAYS_BEFORE DAYS_AFTER < <(python3 - <<'PY'
from datetime import date, timedelta
today = date.today()
def count(offsets):
    days = {today - timedelta(days=n) for n in offsets}
    n = len({d for d in days if (d.year, d.month) == (today.year, today.month)})
    return f"{n}-workout-day" + ("" if n == 1 else "s")
print(count([30, 20, 10, 0]), count([30, 20, 10]))
PY
)
DAYS_BEFORE=${DAYS_BEFORE//-/ }
DAYS_AFTER=${DAYS_AFTER//-/ }
echo "calendar: before='$DAYS_BEFORE' after='$DAYS_AFTER'"
flow "$E2E_DIR/flows/06-fixing-old-mistake.yaml" -e "DAYS_BEFORE=$DAYS_BEFORE" -e "DAYS_AFTER=$DAYS_AFTER" || exit 1
