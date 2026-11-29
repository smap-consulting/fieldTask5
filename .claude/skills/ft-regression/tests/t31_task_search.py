"""The Tasks tab search box filters the task list on the task title."""
import time
from _tasks import make_task, task_row, reject

CATEGORY = "tasks"


def run(t):
    d, app = t.d, t.app
    ref = t.unique("sa")
    make_task(t, "main", ref)
    task_row(t, ref)
    titles = {n.text for n in d.find(rid="toptext")}
    t.check(any(not s.startswith("ftr t-main") for s in titles), f"list has other tasks to hide ({titles})")
    d.tap(rid="menu_filter")
    box = d.wait(rid="search_src_text", timeout=10)
    d.set_field(box, "t-main")
    d.key("KEYCODE_ENTER")                       # Back would collapse the search and clear the filter
    time.sleep(1.5)
    shown = [n.text for n in d.find(rid="toptext")]
    t.check(shown, "matching tasks shown")
    t.check(all("t-main" in s for s in shown), f"only tasks whose title matches ({shown})")
    app.close_search()
    app.tab("Tasks")
    reject(t, ref)
