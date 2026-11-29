"""A case is updated twice through rule-created tasks; it stays one record with its full history."""
CATEGORY = "update existing record"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ref = t.unique("lc")
    ident = t.ident("ftr_case2")
    app.submit("ftr_case2", ref, ("select", "New"), "created")
    first = srv.wait_record(ident, lambda r: r.get("case_ref") == ref)
    thread = first["_thread"]
    for stage, label, log in (("open", "Open", "opened"), ("closed", "Closed", "closed")):
        app.open_task(r"ftr cases2.*", ref)
        app.next()
        app.select(label)
        app.next()
        app.answer_text(log)
        app.save_exit()
        rec = srv.wait_record(ident, lambda r, s=stage: r.get("case_ref") == ref and r.get("stage") == s)
        t.check(rec["_thread"] == thread, f"update to {stage} keeps the case thread")
    same = [r for r in srv.data(ident) if r.get("case_ref") == ref]
    t.check(len(same) == 1, f"one current record for the case ({len(same)})")
    import time
    time.sleep(20)
    pending = [a for a in srv.get("/surveyKPI/myassignments")["data"]
               if a["task"].get("form_id") == ident and a["task"].get("update_id") == same[0]["uuid"]]
    t.check(not pending, "closing the case creates no further task (rule filter)")
