"""Fill a form with text, integer, select and calculate; it auto-sends and the server holds the values."""
CATEGORY = "submission"


def run(t):
    app, srv = t.app, t.srv
    name = t.unique("sub")
    app.submit("ftr_submit", name, "21", ("select", "Green"))
    rec = srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    t.check(rec.get("count") == "21", "integer saved")
    t.check(rec.get("colour") == "green", "select_one saved")
    t.check(rec.get("double") == "42", "calculation evaluated on the device")
    t.check(rec.get("User") == t.env["FT_REG_USER"], "submitted as the test user")
