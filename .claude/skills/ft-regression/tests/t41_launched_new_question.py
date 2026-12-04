"""A question added to a launched form after its launcher was downloaded is submitted with its value."""
import os
import time
from ftr import Fail

CATEGORY = "sub-forms"

XLSX = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "forms", "xlsx")


def run(t):
    d, app, srv = t.d, t.app, t.srv
    pid = t.state["project_id"]
    launched = t.state["forms"]["ftr_launched2"]["s_id"]
    launcher = t.state["forms"]["ftr_launcher2"]["s_id"]

    # The launcher carries the launched form's data model, made when the launcher is downloaded.
    # Start from version 1 of the launched form, and replace the launcher so the phone gets a new
    # copy of it with the version 1 model, whatever an earlier run left on the server
    srv.upload_form(os.path.join(XLSX, "ftr_launched2.xlsx"), "ftr_launched2", pid, launched)
    srv.upload_form(os.path.join(XLSX, "ftr_launcher2.xlsx"), "ftr_launcher2", pid, launcher)
    app.refresh()

    # Version 2 adds a hidden calculated question.  The phone gets it, but keeps the launcher, so
    # the data the launcher passes does not have the new question
    srv.upload_form(os.path.join(XLSX, "ftr_launched2_v2.xlsx"), "ftr_launched2", pid, launched)
    app.refresh()

    pname = t.unique("l2")
    app.open_form("ftr_launcher2")
    app.fill(pname)
    # the first tap after a page change can be swallowed; tap again if the child has not opened
    for attempt in range(3):
        if d.has(rid="text_label", text=r".*Child name 2"):
            break
        launch = [n for n in d.find(text=r"Launch .*") if n.cls.endswith("Button")]
        if launch:
            d.tap(launch[0])
        time.sleep(6)
    d.wait(rid="text_label", text=r".*Child name 2", timeout=30)
    t.check(pname in app.page_text(), "initial data passed to the launched form")
    app.save_exit_child()
    app.save_exit()

    child = srv.wait_record(t.ident("ftr_launched2"), lambda r: r.get("child_name") == pname)
    t.check(child.get("idstring") == "ID-" + pname,
            f"question added after the launcher was downloaded is submitted ({child.get('idstring')!r})")
