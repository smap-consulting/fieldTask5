"""pulldata() reads an attached CSV with the network off."""
CATEGORY = "offline reference data"


def run(t):
    d, app = t.d, t.app
    d.network(False)
    try:
        app.open_form("ftr_pulldata")
        app.fill("banana")
        txt = d.wait(text=r"Price: .*", timeout=20).text
        t.check(txt.strip() == "Price: 1.25", f"CSV value shown offline ({txt!r})")
        app.discard_form()
    finally:
        d.network(True)
