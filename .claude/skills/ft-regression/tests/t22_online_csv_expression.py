"""lookup() with a filter expression (#{column} and ${question}) against a CSV, online."""
from _online import csv_values

CATEGORY = "remote lookup"


def run(t):
    v = csv_values(t, item="apple", cat="veg")
    # veg rows: carrot 7, leek 3; only carrot has qty > 5
    t.check(v["big"] == "carrot", f"expression picks the matching CSV row ({v['big']!r})")
    t.app.discard_form()
