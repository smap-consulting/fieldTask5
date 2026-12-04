"""A draft reopens at the question the user was on when they saved it."""
import time
from ftr import Fail

CATEGORY = "drafts"
FORM = "ftr_draftpos"
ROW = r"ftr_draftpos \(v:\d+\)"


def drafts(t):
    """Filter the Tasks tab to ftr_draftpos drafts."""
    d, app = t.d, t.app
    app.close_search()
    app.tab("Tasks")
    d.tap(rid="menu_filter")
    box = d.wait(rid="search_src_text", timeout=10)
    d.set_field(box, FORM)
    d.key("KEYCODE_ENTER")
    time.sleep(1.5)
    return d.find(rid="toptext", text=ROW)


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("dp")
    app.refresh()
    before = len(drafts(t))
    app.close_search()

    app.open_form(FORM)
    app.answer_text(name)                         # question one
    app.next()
    app.answer_text("two")                        # question two
    app.next()
    d.wait(rid="text_label", text=r".*Draft question three", timeout=20)
    d.hide_keyboard()                             # otherwise Back only closes the keyboard
    d.back()
    d.tap(text=r"(?i)save changes|save as draft")
    end = time.time() + 30
    while time.time() < end and not app.at_main():
        time.sleep(2)

    rows = drafts(t)
    t.check(len(rows) == before + 1, f"draft listed in the Tasks tab ({before} -> {len(rows)})")
    opened = False
    for i in range(len(rows)):                    # several drafts may exist: open the one we saved
        d.tap(drafts(t)[i])
        d.wait(rid="text_label|save_exit_button", timeout=60)
        if d.has(rid="text_label", text=r".*Draft question three"):
            d.hide_keyboard()
            d.back()
            app.d.tap_if(text=r"(?i)ignore changes|discard.*|exit without saving")
            time.sleep(2)
            # the matching draft is the one whose earlier answers are ours; check on reopening below
            opened = i
            break
        app.discard_form()
    if opened is False:
        raise Fail("draft did not reopen at the question it was saved on: " + "; ".join(d.texts()[:6]))

    # Leaving without saving keeps the position: reopen once more, finish it, and the answers
    # given before saving are kept
    d.tap(drafts(t)[opened])
    d.wait(rid="text_label", text=r".*Draft question three", timeout=60)
    app.answer_text("three")
    app.save_exit()
    rec = srv.wait_record(t.ident(FORM), lambda r: r.get("first") == name)
    t.check(rec.get("second") == "two" and rec.get("third") == "three", "finished draft sent with all answers")
