"""lookup() with a filter expression against another form's submitted data, online."""
from _online import linked_values

CATEGORY = "remote lookup"


def run(t):
    app, srv = t.app, t.srv
    name = t.unique("ex")
    app.submit("ftr_submit", name, "6", ("select", "Green"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    v = linked_values(t, name, name)
    t.check(v["colour"] == "green", f"expression finds the record ({v['colour']!r})")
    t.check(v["n"] == "1", f"count with startswith ({v['n']!r})")
    t.app.discard_form()
