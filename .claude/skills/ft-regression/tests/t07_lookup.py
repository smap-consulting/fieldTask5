"""lookup() fetches a value from another survey's submitted data while online."""
CATEGORY = "remote lookup"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("lk")
    app.submit("ftr_submit", name, "5", ("select", "Blue"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    app.open_form("ftr_lookup")
    app.fill(name)
    d.wait(text=r"Found colour: .+", timeout=30)
    txt = d.find(text=r"Found colour: .*")[0].text
    t.check(txt.strip() == "Found colour: blue", f"looked-up value shown ({txt!r})")
    app.discard_form()
