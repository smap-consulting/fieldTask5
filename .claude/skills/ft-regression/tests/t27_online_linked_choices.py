"""lookup_choices() lists another form's records matching a startswith filter, online and current."""
from _online import linked_values, choices

CATEGORY = "remote lookup"


def run(t):
    app, srv = t.app, t.srv
    prefix = t.unique("lc")
    names = [prefix + "a", prefix + "b"]
    for nm in names:
        app.submit("ftr_submit", nm, "1", ("select", "Red"))
    for nm in names:
        srv.wait_record(t.ident("ftr_submit"), lambda r, n=nm: r.get("name") == n)
    linked_values(t, prefix, names[0])
    got = choices(t)
    t.check(got == names, f"choices are exactly the matching records ({got})")
    t.app.discard_form()
