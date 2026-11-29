"""Steps shared by the round-4 task tests (files starting with _ are not run).

ftr_tsrc records create tasks on ftr_task through three rules, chosen by `kind`:
  main   -> "ftr t-main"    address = ref, place
  repeat -> "ftr t-repeat"  repeating task, address = ref
  sched  -> "ftr t-sched"   starts 1 day after the record arrives, lasts 2 hours, address = ref
The ref is shown on the task row (bottomtext), so each test finds its own task.
"""
import time

from ftr import Fail

KIND_LABEL = {"main": "Main", "repeat": "Repeat", "sched": "Scheduled"}


def make_task(t, kind, ref, place=None, geo=None):
    """Submit ftr_tsrc; wait for the rule to create the task on the server; return the assignment."""
    app, d = t.app, t.d
    if geo:
        d.geo(*geo)
    app.open_form("ftr_tsrc")
    app.fill(ref, ("select", KIND_LABEL[kind]), place)
    if geo:
        d.tap(desc="Get point")
        d.wait(text=r"Latitude: .*", timeout=60)
    app.save_exit()
    t.srv.wait_record(t.ident("ftr_tsrc"), lambda r: r.get("ref") == ref)
    return server_task(t, ref)


def server_task(t, ref, timeout=120):
    end = time.time() + timeout
    while time.time() < end:
        for a in t.srv.get("/surveyKPI/myassignments").get("data", []):
            if ref in (a.get("task", {}).get("address") or ""):
                return a
        time.sleep(5)
    raise Fail(f"no task with address {ref} on the server after {timeout}s")


def task_row(t, ref, tries=4):
    """Refresh until the Tasks tab shows the task whose address contains ref; return its rows
    as {"title", "time", "address", "menu"} nodes."""
    d, app = t.d, t.app
    for _ in range(tries):
        app.refresh()
        app.tab("Tasks")
        row = find_row(t, ref)
        if row:
            return row
        time.sleep(5)
    raise Fail(f"task {ref} not in the Tasks tab")


def find_row(t, ref, scrolls=6):
    d = t.d
    for _ in range(scrolls):
        ns = d.nodes()
        addr = [n for n in ns if n.rid == "bottomtext" and ref in n.text]
        if addr:
            a = addr[0]
            above = lambda rid: max((n for n in ns if n.rid == rid and n.cy <= a.cy),
                                    key=lambda n: n.cy, default=None)
            menu = min((n for n in ns if n.rid == "menu_button"), key=lambda n: abs(n.cy - a.cy), default=None)
            return {"title": above("toptext"), "time": above("middletext"), "address": a, "menu": menu}
        d.scroll_down()
    return None


def reject(t, ref):
    """Swipe the task away with a reason so it does not pile up on later runs.  Cleanup only: a miss
    (the swipe sometimes lands as a tap and opens a form) is logged, never a failure."""
    d, app = t.d, t.app
    try:
        app.tab("Tasks")
        row = find_row(t, ref)
        if not row:
            return
        w, _ = d.size()
        y = row["address"].cy
        d.swipe(int(w * 0.2), y, int(w * 0.85), y, 400)
        reason = d.wait(rid="input_reason", timeout=15)
        d.set_field(reason, "regression cleanup")
        d.hide_keyboard()
        d.tap(rid="ok")
        time.sleep(2)
    except Exception as e:
        t.log(f"cleanup: could not reject task {ref} ({e})")
        if not app.at_main():
            app.discard_form()
        app.settle()
