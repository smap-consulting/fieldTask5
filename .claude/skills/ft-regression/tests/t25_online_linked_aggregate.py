"""lookup() count and sum over another form's records, including ones just submitted, with no refresh."""
from _online import linked_values, num

CATEGORY = "remote lookup"


def run(t):
    app, srv = t.app, t.srv
    prefix = t.unique("ag")
    for suffix, count, colour in (("a", "3", "Red"), ("b", "4", "Blue")):
        app.submit("ftr_submit", prefix + suffix, count, ("select", colour))
    for suffix in "ab":
        srv.wait_record(t.ident("ftr_submit"), lambda r, s=suffix: r.get("name") == prefix + s)
    v = linked_values(t, prefix, prefix + "b")
    t.check(num(v["n"]) == 2, f"count of records starting {prefix} ({v['n']!r})")
    t.check(num(v["total"]) == 7, f"sum of their counts ({v['total']!r})")
    t.app.discard_form()
