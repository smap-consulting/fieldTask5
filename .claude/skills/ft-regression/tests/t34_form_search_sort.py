"""The Forms tab search box filters forms by name, and the sort menu orders them."""
import re

CATEGORY = "forms list"


def names(t):
    return [re.sub(r" \(v:\d+\)$", "", n.text) for n in t.d.find(rid="toptext")]


def run(t):
    d, app = t.d, t.app
    app.refresh()
    app.tab("Forms")
    d.tap(rid="menu_filter")
    box = d.wait(rid="search_src_text", timeout=10)
    d.set_field(box, "ftr_online")
    d.key("KEYCODE_ENTER")                       # Back would collapse the search and clear the filter
    import time; time.sleep(1.5)
    got = sorted(names(t))
    t.check(got == ["ftr_online_csv", "ftr_online_linked"], f"search keeps only matching forms ({got})")
    app.close_search()
    app.tab("Forms")
    offered = sorted(f["name"] for f in t.srv.get("/surveyKPI/myassignments")["forms"])
    for label, want in (("Name, Z-A", offered[-1]), ("Name, A-Z", offered[0])):
        d.tap(rid="menu_sort")
        d.tap(text=re.escape(label))
        first = names(t)[0]
        t.check(first == want, f"sort {label}: first form is {want} ({first})")
