"""lookup() with sum and count over the CSV rows matching a value, online."""
from _online import csv_values, num

CATEGORY = "remote lookup"


def run(t):
    v = csv_values(t, item="leek", cat="fruit")
    # fruit rows: apple 10, banana 20, cherry 5
    t.check(num(v["total"]) == 35, f"sum of fruit qty ({v['total']!r})")
    t.check(num(v["n"]) == 3, f"count of fruit rows ({v['n']!r})")
    t.check(v["qty"] == "3", f"plain lookup alongside ({v['qty']!r})")
    t.app.discard_form()
