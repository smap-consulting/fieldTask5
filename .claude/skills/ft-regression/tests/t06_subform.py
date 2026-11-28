"""A launcher form opens its child form, passes initial data and stores the parent key."""
import time
from ftr import Fail

CATEGORY = "sub-forms"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    pname = t.unique("par")
    app.open_form("ftr_launcher")
    app.fill(pname)
    # the first tap after a page change can be swallowed; tap again if the child has not opened
    for attempt in range(3):
        if d.has(rid="text_label", text=r".*Child name"):
            break
        launch = [n for n in d.find(text=r"Launch .*") if n.cls.endswith("Button")]
        if launch:
            d.tap(launch[0])
        time.sleep(6)
    d.wait(rid="text_label", text=r".*Child name", timeout=30)
    t.check(pname in app.page_text(), "initial data passed to the launched form")
    app.save_exit_child()
    app.save_exit()
    parent = srv.wait_record(t.ident("ftr_launcher"), lambda r: r.get("parent_name") == pname)
    # the server links them once both have arrived: the child's key question gets the parent's prikey
    child = srv.wait_record(t.ident("ftr_launched"),
                            lambda r: r.get("child_name") == pname and r.get("parent_key"))
    t.check(parent.get("launch", "").endswith(child["uuid"]), "parent records the launched child's instance id")
    t.check(child["parent_key"] == parent["prikey"], f"child key question holds the parent key ({child['parent_key']})")
