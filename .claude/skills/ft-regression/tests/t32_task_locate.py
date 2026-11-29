"""A task with a location can be located on the map; one without has Locate and Directions disabled."""
import time
from _tasks import make_task, task_row, reject

CATEGORY = "tasks"

LAT, LON = -27.4689, 153.0235   # Brisbane CBD


def options(t, ref):
    row = task_row(t, ref)
    t.d.tap(row["menu"])
    t.d.wait(rid="locate", timeout=10)
    return {n.rid: n for n in t.d.nodes() if n.rid in ("accept", "locate", "directions", "sms", "phone", "reject")}


def run(t):
    d, app = t.d, t.app
    near, none = t.unique("lg"), t.unique("ln") + "x"
    a = make_task(t, "main", near, geo=(LAT, LON))
    c = a["location"]["geometry"]["coordinates"]
    lon, lat = map(float, c[0].split()) if isinstance(c[0], str) else c[:2]     # "lon lat" or [lon, lat]
    t.check(abs(lat - LAT) < 0.001 and abs(lon - LON) < 0.001, f"server task location from the record ({lat},{lon})")
    make_task(t, "main", none)
    opts = options(t, none)
    t.check(not opts["locate"].enabled and not opts["directions"].enabled, "no location: Locate/Directions disabled")
    t.check(not opts["sms"].enabled and not opts["phone"].enabled, "no phone: SMS/Phone disabled")
    d.back()
    opts = options(t, near)
    t.check(opts["locate"].enabled and opts["directions"].enabled, "located task: Locate/Directions enabled")
    d.tap(opts["locate"])
    time.sleep(3)
    t.check(not d.has(rid="bottomtext"), "Locate switched from the task list to the map")
    app.tab("Tasks")
    reject(t, near)
    reject(t, none)
