"""The trail recorded while the device moves reaches the server: /api/v1/users/{ident}/trail has a
point near every place visited, timed during the walk.  Tracking flavours only (max)."""
import math, time, urllib.error
from ftr import Skip

CATEGORY = "location tracking"

# a short walk in Kelvin Grove, about 60 m between fixes (different from t12's so the points are new)
WALK = [(-27.4530, 153.0120), (-27.4525, 153.0124), (-27.4520, 153.0128), (-27.4515, 153.0132)]
NEAR_M = 40


def lonlat(x, y):
    """Web Mercator (EPSG:3857) metres to degrees."""
    r = 6378137.0
    return math.degrees(x / r), math.degrees(2 * math.atan(math.exp(y / r)) - math.pi / 2)


def metres(a, b):
    (lat1, lon1), (lat2, lon2) = a, b
    k = 111320.0
    return math.hypot((lat1 - lat2) * k, (lon1 - lon2) * k * math.cos(math.radians(lat1)))


def trail(t, start, end):
    return t.srv.get(f"/api/v1/users/{t.env['FT_REG_USER']}/trail?startDate={start}&endDate={end}")


def run(t):
    d, app, srv = t.d, t.app, t.srv
    now = int(time.time() * 1000)
    try:
        trail(t, now - 60000, now)
    except urllib.error.HTTPError as e:
        if e.code in (401, 403):
            raise Skip("the test user needs the analyst privilege to read trails")
        if e.code == 404:
            raise Skip("server has no /api/v1/users/{ident}/trail (needs smapserver2 with the trail api)")
        raise
    try:                                              # the api refuses a period it cannot serve
        trail(t, now, now - 1)
        t.check(False, "reversed dates refused")
    except urllib.error.HTTPError as e:
        t.check(e.code == 400, f"reversed dates refused with 400 ({e.code})")

    if t.flavour != "max":
        raise Skip("this flavour never tracks (standard does not); run on max")
    if srv.get("/surveyKPI/myassignments")["settings"].get("ft_send_location") != "on":
        raise Skip("tracking is off for the organisation (ft_send_location)")
    app.refresh()
    t.check(d.pref("smap_gps_trail") == "true", "tracking switched on from the server setting")

    start = int(time.time() * 1000) - 5000
    for lat, lon in WALK:
        d.geo(lat, lon)
        time.sleep(8)
    end = int(time.time() * 1000) + 5000
    app.refresh()                                     # sends the trail

    pts = []
    deadline = time.time() + 90                       # the upload is processed asynchronously
    while time.time() < deadline:
        feats = trail(t, start, end + 120000).get("features") or []
        pts = [(lonlat(*p["coordinates"])[::-1], p.get("rawTime", 0)) for f in feats for p in f.get("points", [])]
        if all(any(metres(w, p) < NEAR_M for p, _ in pts) for w in WALK):
            break
        time.sleep(5)
    t.log(f"{len(pts)} trail points on the server")
    missing = [w for w in WALK if not any(metres(w, p) < NEAR_M for p, _ in pts)]
    t.check(not missing, f"a trail point within {NEAR_M} m of every place visited (missing {missing})")
    times = [rt for _, rt in pts if rt]
    t.check(times and all(start - 60000 <= rt <= end + 60000 for rt in times),
            "trail points are timed during the walk")
