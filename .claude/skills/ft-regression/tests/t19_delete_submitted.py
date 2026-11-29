"""The server's delete-after-send setting decides whether a sent form's files stay on the device."""
import time
CATEGORY = "server-pushed settings"


def instance_dirs(d):
    import ftr
    out = d.sh(f"ls -d /sdcard/Android/data/{ftr.PKG}/files/projects/*/instances/*/ 2>/dev/null")
    return {l.strip().rstrip("/").split("/")[-1] for l in out.splitlines() if l.strip()}


def run(t):
    d, app, srv = t.d, t.app, t.srv
    delete = bool(srv.get("/surveyKPI/myassignments")["settings"].get("ft_delete_submitted"))
    before = instance_dirs(d)
    name = t.unique("del")
    app.submit("ftr_submit", name, "2", ("select", "Red"))
    srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    time.sleep(5)
    new = instance_dirs(d) - before
    if delete:
        t.check(not new, f"sent instance deleted from the device (setting on) {sorted(new)}")
    else:
        t.check(len(new) == 1, "sent instance kept on the device (setting off)")
