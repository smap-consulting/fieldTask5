"""A geopoint takes the device GPS position and the server stores it as a point."""
CATEGORY = "location capture"

LAT, LON = -27.4517, 153.0136   # Kelvin Grove, Brisbane


def run(t):
    d, app, srv = t.d, t.app, t.srv
    site = t.unique("geo")
    d.geo(LAT, LON)
    app.open_form("ftr_geo")
    app.fill(site)
    d.tap(desc="Get point")
    d.wait(text=r"Latitude: .*", timeout=60)
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_geo"), lambda r: r.get("site") == site)
    lon, lat = rec["loc"]["coordinates"][:2]
    t.check(abs(lat - LAT) < 0.001 and abs(lon - LON) < 0.001, f"stored point matches the GPS fix ({lat},{lon})")
