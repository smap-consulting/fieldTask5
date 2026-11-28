"""A submission fires a task rule; the task downloads prepopulated, is completed and uploads."""
import time
from ftr import Fail

CATEGORY = "tasks"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ref = t.unique("task")
    app.submit("ftr_task_src", ref)
    srv.wait_record(t.ident("ftr_task_src"), lambda r: r.get("ref") == ref)
    # the rule runs when the submission is processed; refresh until the task arrives
    task = None
    for _ in range(8):
        app.refresh()
        app.tab("Tasks")
        f = d.find(rid="toptext", text=r"ftr tasks.*")
        if f:
            task = f[0]; break
        time.sleep(10)
    if not task:
        raise Fail("task from rule 'ftr tasks' never downloaded")
    t.log(f"task: {task.text}")
    d.tap(task)
    d.wait(rid="text_label", timeout=30)
    t.check(ref in app.page_text(), "task prepopulated with the source record's ref")
    app.next()
    app.answer_text("done " + ref)
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_task"), lambda r: r.get("ref") == ref)
    t.check(rec.get("result") == "done " + ref, "task result uploaded")
    app.refresh()
    app.tab("Tasks")
    t.check(not d.find(rid="toptext", text=r"ftr tasks.*"), "completed task left the task list")
