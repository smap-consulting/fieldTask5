"""A repeating task stays on the device after it is completed; each completion is a new record.

Uses the console-created task "ftr repeat task" (repeat ticked, assigned to the test user, form
ftr_task).  Rules cannot make repeating tasks: the server always stores rule tasks with repeat off.
"""
import time
from ftr import Skip

CATEGORY = "tasks"
TITLE = r"ftr repeat task.*"


def assigned(srv):
    return [a for a in srv.get("/surveyKPI/myassignments").get("data", [])
            if a["task"]["title"] == "ftr repeat task"]


def run(t):
    d, app, srv = t.d, t.app, t.srv
    tasks = assigned(srv)
    if not tasks:
        raise Skip("console task 'ftr repeat task' missing (see SKILL.md server setup)")
    t.check(tasks[0]["task"].get("repeat") is True, "server marks the task as repeating")
    ref = t.unique("rp")
    for n in (1, 2):
        app.refresh()
        app.tab("Tasks")
        row = d.wait(rid="toptext", text=TITLE, timeout=30)
        d.tap(row)
        d.wait(rid="text_label", timeout=60)
        app.fill(f"{ref}-{n}", f"repeat {n}")
        app.save_exit()
        srv.wait_record(t.ident("ftr_task"), lambda r, n=n: r.get("ref") == f"{ref}-{n}")
    recs = [r for r in srv.data(t.ident("ftr_task")) if r.get("ref", "").startswith(ref + "-")]
    t.check(len(recs) == 2 and len({r["uuid"] for r in recs}) == 2, f"two separate records ({len(recs)})")
    app.refresh()
    app.tab("Tasks")
    time.sleep(1)
    d.tap(rid="menu_filter")                     # the list can be longer than the screen
    d.set_field(d.wait(rid="search_src_text", timeout=10), "ftr repeat task")
    d.key("KEYCODE_ENTER")
    time.sleep(1.5)
    rows = d.find(rid="toptext", text=TITLE)
    app.close_search()
    t.check(len(rows) == 1, f"repeating task still in the task list, once ({len(rows)} rows)")
    t.check(bool(assigned(srv)), "server still assigns the repeating task")
