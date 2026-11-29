"""lookup_choices() builds a choice list from the CSV rows matching an answer, online."""
from _online import csv_values, choices

CATEGORY = "remote lookup"


def run(t):
    csv_values(t, item="apple", cat="veg")
    got = choices(t)
    t.check(got == ["carrot", "leek"], f"only veg rows offered ({got})")
    t.app.discard_form()
