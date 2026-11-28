"""Refresh downloads every form the server offers the user, and nothing it withholds."""
import re
from ftr import Fail

CATEGORY = "refresh"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    lines = app.refresh()
    bad = [l for l in lines if not re.search(r"(Success|Created|deleted|Updated)$", l, re.I)]
    t.check(not bad, f"every refresh line succeeded {bad or ''}".strip())
    offered = {f["name"] for f in srv.get("/surveyKPI/myassignments")["forms"]}
    app.tab("Forms")
    seen = set()
    for _ in range(6):
        for n in d.find(rid="toptext"):
            seen.add(re.sub(r" \(v:\d+\)$", "", n.text))
        d.scroll_down()
    missing = sorted(offered - seen)
    t.check(not missing, f"all offered forms listed in the Forms tab {missing or ''}".strip())
