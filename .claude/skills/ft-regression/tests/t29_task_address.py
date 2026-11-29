"""A rule's address columns from the source record are shown on the task row."""
from _tasks import make_task, task_row, reject

CATEGORY = "tasks"


def run(t):
    ref = t.unique("ad")
    place = "Kelvin Grove " + ref[-4:]
    a = make_task(t, "main", ref, place=place)
    t.check(place in a["task"]["address"], "server task address holds the place")
    row = task_row(t, ref)
    txt = row["address"].text
    t.check(ref in txt and place in txt, f"task row shows the address columns ({txt!r})")
    t.check(row["title"] is not None and row["title"].text.startswith("ftr t-main"), "row is the rule's task")
    reject(t, ref)
