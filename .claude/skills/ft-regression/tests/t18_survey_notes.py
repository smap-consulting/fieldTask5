"""Add Comment notes are saved with the submission as its survey notes."""
CATEGORY = "notes"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("nt")
    note = "note " + name
    app.open_form("ftr_submit")
    app.answer_text(name)
    d.tap(desc="More options")
    d.tap(text="Add Comment")
    box = d.wait(rid="survey_notes", timeout=20)
    d.tap(box)
    d.key("KEYCODE_MOVE_END")
    d.type(note)
    d.hide_keyboard()
    d.tap(rid="save_button")
    d.wait(rid="text_label", timeout=20)
    app.next()
    app.fill("4", ("select", "Blue"))
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    t.check(note in (rec.get("Survey Notes") or ""), f"survey notes uploaded ({rec.get('Survey Notes')!r})")
