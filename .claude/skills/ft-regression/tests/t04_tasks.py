"""A submission fires a task rule; the task downloads prepopulated, is completed and uploads."""
import time
from ftr import Fail

CATEGORY = "tasks"


def task_rows(t):
    """Tasks tab rows for the rule's tasks, filtered on the title: other tests leave tasks
    behind, so the list can be longer than the screen."""
    d, app = t.d, t.app
    app.close_search()
    app.tab("Tasks")
    d.tap(rid="menu_filter")
    box = d.wait(rid="search_src_text", timeout=10)
    d.set_field(box, "ftr tasks")
    d.key("KEYCODE_ENTER")
    time.sleep(1.5)
    return d.find(rid="toptext", text=r"ftr tasks.*")


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ref = t.unique("task")
    app.submit("ftr_task_src", ref)
    srv.wait_record(t.ident("ftr_task_src"), lambda r: r.get("ref") == ref)
    # the rule runs when the submission is processed; refresh until the task arrives.  Tasks
    # left by an earlier run can also be listed, so open the one showing this run's ref
    opened = False
    count = 0
    for _ in range(8):
        app.close_search()
        app.refresh()
        count = len(task_rows(t))
        for i in range(count):
            rows = task_rows(t)
            if i >= len(rows):
                break
            d.tap(rows[i])
            d.wait(rid="text_label", timeout=30)
            if ref in app.page_text():
                opened = True
                break
            app.discard_form()
        if opened:
            break
        time.sleep(10)
    if not opened:
        raise Fail("task from rule 'ftr tasks' never downloaded")
    t.check(ref in app.page_text(), "task prepopulated with the source record's ref")
    app.next()
    app.answer_text("done " + ref)
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_task"), lambda r: r.get("ref") == ref)
    t.check(rec.get("result") == "done " + ref, "task result uploaded")
    app.refresh()
    after = len(task_rows(t))
    app.close_search()
    t.check(after == count - 1, f"completed task left the task list ({count} -> {after})")
