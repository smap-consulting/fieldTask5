"""pulldata('linked_...') reads another survey's submitted data, downloaded with the form, offline."""
CATEGORY = "offline reference data"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("ln")
    app.submit("ftr_submit", name, "8", ("select", "Red"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    app.refresh()                       # the linked data file is rebuilt and downloaded
    d.network(False)
    try:
        app.open_form("ftr_linked")
        app.fill(name)
        txt = d.wait(text=r"Linked colour: .*", timeout=20).text
        t.check(txt.strip() == "Linked colour: red", f"value from the linked survey shown offline ({txt!r})")
        app.discard_form()
    finally:
        d.network(True)
