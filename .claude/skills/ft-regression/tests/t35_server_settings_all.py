"""Every boolean device setting the server pushes (ft_*) is applied to the device preferences."""
CATEGORY = "server-pushed settings"

# server setting -> device preference (ProjectKeys)
BOOL = {
    "ft_location_trigger": "location_trigger",
    "ft_odk_style_menus": "odk_style_menus",
    "ft_specify_instancename": "odk_instancename",
    "ft_mark_finalized": "odk_mark_finalized",
    "ft_prevent_disable_track": "disable_prevent_track",
    "ft_admin_menu": "odk_admin_menu",
    "ft_server_menu": "admin_server_menu",
    "ft_meta_menu": "admin_meta_menu",
    "ft_exit_track_menu": "smap_exit_track_menu",
    "ft_bg_stop_menu": "smap_bg_stop_menu",
    "ft_review_final": "review_final",
    "ft_force_token": "force_token",
    "ft_offline_maps": "offline_maps",
}


def run(t):
    d, app = t.d, t.app
    app.refresh()
    st = t.srv.get("/surveyKPI/myassignments")["settings"]
    bad = []
    for sk, pk in BOOL.items():
        if sk not in st:
            continue
        got = d.pref(pk)
        if got is None or (got == "true") != bool(st[sk]):
            bad.append(f"{sk}={st[sk]} but {pk}={got}")
    t.check(not bad, "boolean settings applied: " + "; ".join(bad))
    geo = d.pref("enable_geofence")
    t.check(geo == ("true" if st.get("ft_enable_geofence") in (None, "on") else "false"), f"geofence ({geo})")
    if st.get("ft_delete") in ("on", "off"):
        got = d.pref("delete_send")
        t.check(got == ("true" if st["ft_delete"] == "on" else "false"), f"delete after send ({got})")
    if st.get("ft_send") in ("off", "wifi_only", "wifi_and_cellular"):
        got = d.pref("autosend")
        t.check(got == st["ft_send"], f"auto send {st['ft_send']} ({got})")
