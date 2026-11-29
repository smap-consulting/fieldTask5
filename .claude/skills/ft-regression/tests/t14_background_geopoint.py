"""A background-geopoint records the location, unseen, when its trigger question changes."""
CATEGORY = "location capture"

LAT, LON = -27.4530, 153.0120


def run(t):
    d, app, srv = t.d, t.app, t.srv
    sample = t.unique("bg")
    d.geo(LAT, LON)
    app.open_form("ftr_bggeo")
    t.check(not d.has(desc="Get point") and not d.has(text=r"(?i).*geopoint.*"), "no location question shown")
    app.answer_text(sample)
    # the point is taken a few seconds after the trigger changes
    import time
    for _ in range(3):
        d.geo(LAT, LON)
        time.sleep(4)
    app.save_exit()
    rec = srv.wait_record(t.ident("ftr_bggeo"), lambda r: r.get("sample_id") == sample)
    loc = rec.get("sample_loc") or {}
    t.check(isinstance(loc, dict) and loc.get("coordinates"), f"location recorded ({loc})")
    lon, lat = loc["coordinates"][:2]
    t.check(abs(lat - LAT) < 0.001 and abs(lon - LON) < 0.001, f"recorded where the device was ({lat},{lon})")
