"""Location tracking follows the flavour: standard never tracks; tracking flavours record and send a trail."""
import os, sqlite3, subprocess, tempfile, time
import ftr
from ftr import Fail, Skip

CATEGORY = "location tracking"

# a short walk in Kelvin Grove, about 60 m between fixes
WALK = [(-27.4517, 153.0136), (-27.4512, 153.0140), (-27.4507, 153.0144), (-27.4502, 153.0148)]


def trace_rows(d):
    """Rows in the device's trace table (pulled to the host; the emulator has no sqlite3)."""
    path = d.sh(f"find /sdcard/Android/data/{ftr.PKG}/ -name trace.db 2>/dev/null").strip().splitlines()
    if not path:
        return 0
    tmp = tempfile.mkdtemp()
    for suffix in ("", "-journal", "-wal"):
        subprocess.run(["adb", "-s", d.serial, "pull", path[0] + suffix, tmp], capture_output=True)
    try:
        con = sqlite3.connect(os.path.join(tmp, "trace.db"))
        return con.execute("select count(*) from trace").fetchone()[0]
    finally:
        con.close()


def run(t):
    d, app, srv = t.d, t.app, t.srv
    if srv.get("/surveyKPI/myassignments")["settings"].get("ft_send_location") != "on":
        raise Skip("tracking is off for the organisation (ft_send_location)")
    app.refresh()                      # picks up the organisation setting
    t.check(d.pref("smap_override_location") == "true", "server tracking setting applied (local setting locked)")
    tracking = d.pref("smap_gps_trail") == "true"
    if t.flavour == "max":
        t.check(tracking, "fieldTaskMax switched tracking on from the server setting")
    elif not tracking:
        # standard forces tracking off whatever the server says
        raise Skip("this build's flavour never tracks (standard does not); trail upload needs a tracking "
                   "flavour such as fieldTaskMax - tracking stayed off as designed")
    before = trace_rows(d)
    for lat, lon in WALK:
        d.geo(lat, lon)
        time.sleep(8)
    recorded = trace_rows(d)
    t.check(recorded > before, f"trail points recorded while moving ({before} -> {recorded})")
    t.state.setdefault("runtime", {})["t12_after"] = int(time.time())
    app.refresh()
    time.sleep(3)
    left = trace_rows(d)
    t.check(left < recorded, f"points sent and cleared on refresh ({recorded} -> {left})")
    t.log("verify on the server: /surveyKPI/usertrail/trail for the test user shows points near "
          f"{WALK[-1]} (needs an analyst login, see SKILL.md)")
