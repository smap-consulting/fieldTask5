"""Smap widgets render: chart and geocompound."""
CATEGORY = "smap widgets"


def run(t):
    d, app = t.d, t.app
    app.open_form("ftr_widgets")
    ns = d.nodes()
    # the chart (MPAndroidChart) shows as a large ViewGroup in the answer area
    ans = d.find(rid="answer_container", nodes=ns)
    chart = [n for n in ns if ans and n.cls == "android.view.ViewGroup" and not n.rid
             and n.y1 >= ans[0].y1 and n.y2 <= ans[0].y2 and n.y2 - n.y1 >= 400]
    t.check(bool(chart), "chart view drawn in the answer area")
    app.next()
    t.check(d.has(rid="simple_button", text=r".*Compound.*"), "geocompound widget shows its map button")
    d.tap(rid="simple_button")
    act = ""
    import time
    for _ in range(10):
        act = d.activity()
        if "Compound" in act or "Geo" in act:
            break
        time.sleep(1)
    t.check("Compound" in act or "Geo" in act, f"geocompound map opens ({act})")
    d.back()
    app.discard_form()
