"""lookup() reads a value from a CSV attached to the form, on the server, while online."""
from _online import csv_values

CATEGORY = "remote lookup"


def run(t):
    v = csv_values(t, item="banana", cat="veg")
    t.check(v["qty"] == "20", f"qty for banana looked up from the CSV ({v['qty']!r})")
    t.app.discard_form()
