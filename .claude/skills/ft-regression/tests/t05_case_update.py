"""A task to update an existing record opens it with its data; submitting updates it in place."""
import time
from ftr import Fail

CATEGORY = "update existing record"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ref = t.unique("case")
    ident = t.ident("ftr_case")
    app.submit("ftr_case", ref, ("select", "New"), "opened")
    srv.wait_record(ident, lambda r: r.get("case_ref") == ref)
    task = None
    for _ in range(8):
        app.refresh()
        app.tab("Tasks")
        # several case tasks may exist; open each until the one for this record shows
        for n in d.find(rid="toptext", text=r"ftr cases.*"):
            d.tap(n)
            d.wait(rid="text_label", timeout=30)
            if ref in app.page_text():
                task = n; break
            app.discard_form()
            app.tab("Tasks")
        if task:
            break
        time.sleep(10)
    if not task:
        raise Fail("update task for the new case never downloaded")
    app.next()
    app.select("Done")
    app.next()
    t.check("opened" in app.page_text(), "existing notes loaded into the form")
    app.answer_text("closed")
    app.save_exit()
    rec = srv.wait_record(ident, lambda r: r.get("case_ref") == ref and r.get("stage") == "done")
    t.check(rec.get("notes") == "closed", "record updated with the new notes")
    same = [r for r in srv.data(ident) if r.get("case_ref") == ref]
    t.check(len(same) == 1, f"record updated in place, not duplicated ({len(same)} found)")
