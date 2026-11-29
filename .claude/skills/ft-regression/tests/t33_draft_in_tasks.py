"""A form saved as a draft appears in the Tasks tab; reopening it there continues and sends it."""
import time
from ftr import Fail

CATEGORY = "tasks"
ROW = r"ftr_submit \(v:\d+\)"


def drafts(t):
    """Filter the Tasks tab to ftr_submit drafts (the list can be longer than the screen)."""
    d, app = t.d, t.app
    app.close_search()
    app.tab("Tasks")
    d.tap(rid="menu_filter")
    box = d.wait(rid="search_src_text", timeout=10)
    d.set_field(box, "ftr_submit")
    d.key("KEYCODE_ENTER")
    time.sleep(1.5)
    return d.find(rid="toptext", text=ROW)


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("dr")
    before = len(drafts(t))
    app.close_search()
    app.open_form("ftr_submit")
    app.answer_text(name)
    d.back()
    d.tap(text=r"(?i)save changes|save as draft")
    end = time.time() + 30
    while time.time() < end and not app.at_main():
        time.sleep(2)
    rows = drafts(t)
    t.check(len(rows) == before + 1, f"draft listed in the Tasks tab ({before} -> {len(rows)})")
    t.check(not any(r.get("name") == name for r in srv.data(t.ident("ftr_submit"))), "draft not sent")
    opened = False
    for i in range(len(rows)):                    # several drafts may exist: open the one with our name
        d.tap(drafts(t)[i])
        d.wait(rid="text_label|save_exit_button", timeout=60)
        if name in app.page_text():
            opened = True
            break
        app.discard_form()
    if not opened:
        raise Fail("could not reopen the draft from the Tasks tab")
    app.fill(None, "4", ("select", "Green"))
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    t.check(rec.get("colour") == "green" and rec.get("count") == "4", "completed draft sent with all answers")
    app.refresh()
    after = len(drafts(t))
    app.close_search()
    t.check(after == before, f"draft left the Tasks tab once sent ({after})")
