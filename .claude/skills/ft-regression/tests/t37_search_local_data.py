"""search_local_data: pulldata('linked_...') includes a record still unsent on the device."""
CATEGORY = "offline reference data"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("lo")
    app.refresh()                                  # get ftr_local and its linked data while online
    app.find_form_row("ftr_local") or app.refresh()
    d.network(False)
    try:
        app.submit("ftr_submit", name, "2", ("select", "Blue"))      # cannot send: stays on the device
        app.open_form("ftr_local")
        app.fill(name)
        txt = d.wait(text=r"Local colour: .*", timeout=30).text.strip()
        t.check(txt == "Local colour: blue", f"unsent record found by pulldata ({txt!r})")
        app.discard_form()
    finally:
        d.network(True)
    app.refresh()                                  # sends the queued record
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name, timeout=180)
