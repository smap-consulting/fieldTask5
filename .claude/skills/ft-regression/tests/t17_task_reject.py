"""Swiping a task rejects it with a reason; after refresh the server no longer assigns it."""
import time
from ftr import Fail

CATEGORY = "tasks"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ref = t.unique("rej")
    ident = t.ident("ftr_case")
    app.submit("ftr_case", ref, ("select", "New"), "to reject")
    rec = srv.wait_record(ident, lambda r: r.get("case_ref") == ref)
    app.server_task(srv, ident, rec["uuid"])
    app.refresh()
    app.tab("Tasks")
    # several case tasks can share a title: open each to find the one for this record
    target = None
    for i in range(len(d.find(rid="toptext", text=r"ftr cases .*"))):
        rows = d.find(rid="toptext", text=r"ftr cases .*")
        d.tap(rows[i])
        d.wait(rid="text_label", timeout=60)
        hit = ref in app.page_text()
        app.discard_form()
        app.tab("Tasks")
        if hit:
            target = d.find(rid="toptext", text=r"ftr cases .*")[i]
            break
    if not target:
        raise Fail("could not find the task row for the new case")
    w, _ = d.size()
    d.swipe(int(w * 0.2), target.cy, int(w * 0.85), target.cy, 400)
    reason = d.wait(rid="input_reason", timeout=15)
    d.set_field(reason, "regression reject")
    d.hide_keyboard()
    d.tap(rid="ok")
    time.sleep(2)
    app.refresh()
    end = time.time() + 90
    while time.time() < end:
        still = [a for a in srv.get("/surveyKPI/myassignments")["data"] if a["task"].get("update_id") == rec["uuid"]]
        if not still:
            break
        time.sleep(5)
    t.check(not still, "server no longer assigns the rejected task")
