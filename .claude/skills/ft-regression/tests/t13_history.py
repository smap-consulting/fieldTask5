"""Sent forms are listed in History."""
CATEGORY = "history"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("hist")
    app.submit("ftr_submit", name, "3", ("select", "Red"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    d.tap(desc="More options")
    d.tap(text="History")
    d.wait(text=r".*ftr_submit.*", timeout=20)
    t.check(d.has(text=r".*ftr_submit.*"), "sent ftr_submit instance listed in History")
    d.back()
