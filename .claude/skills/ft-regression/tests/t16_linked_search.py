"""search('linked_...') builds a choice list from another survey's submitted records."""
CATEGORY = "remote lookup"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    name = t.unique("sr")
    app.submit("ftr_submit", name, "9", ("select", "Green"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    app.refresh()
    app.open_form("ftr_linked")
    app.fill(name, None)
    t.check(d.has(text=name), f"submitted record {name} offered as a choice")
    others = [n.text for n in d.find(rid="text_label") if n.cls.endswith("RadioButton") and n.text != name]
    t.check(not others, f"filter keeps only the matching record ({others})")
    app.discard_form()
