"""Settings pushed by the server are applied: hidden forms are absent, device settings match."""
import re
CATEGORY = "server-pushed settings"


def run(t):
    d, app, srv = t.d, t.app, t.srv
    ma = srv.get("/surveyKPI/myassignments")
    names = {f["name"] for f in ma["forms"]}
    t.check("ftr_hidden" not in names, "hide-on-device form not offered to the device")
    app.tab("Forms")
    seen = []
    for _ in range(6):
        seen += [n.text for n in d.find(rid="toptext")]
        d.scroll_down()
    t.check(not any(s.startswith("ftr_hidden") for s in seen), "hidden form not in the Forms tab")
    st = ma["settings"]
    pol = d.pref("pw_policy")
    t.check(pol is not None and int(pol) == int(st["ft_pw_policy"]), f"password policy applied ({pol})")
    odk = d.pref("smap_odk_style_menus")
    t.check(odk is None or (odk == "true") == bool(st["ft_odk_style_menus"]), f"menu style applied ({odk})")
