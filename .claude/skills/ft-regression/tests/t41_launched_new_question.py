"""A question added to a launched form after its launcher was downloaded is submitted with its value."""
import os, re, sqlite3, subprocess, tempfile, time
import ftr
from ftr import Fail

CATEGORY = "sub-forms"

XLSX = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "forms", "xlsx")


def run(t):
    d, app, srv = t.d, t.app, t.srv
    pid = t.state["project_id"]
    launched = t.state["forms"]["ftr_launched2"]["s_id"]
    launcher = t.state["forms"]["ftr_launcher2"]["s_id"]

    # The launcher carries the launched form's data model, made when the launcher is downloaded.
    # Start from version 1 of the launched form, and replace the launcher so the phone gets a new
    # copy of it with the version 1 model, whatever an earlier run left on the server
    srv.upload_form(os.path.join(XLSX, "ftr_launched2.xlsx"), "ftr_launched2", pid, launched)
    srv.upload_form(os.path.join(XLSX, "ftr_launcher2.xlsx"), "ftr_launcher2", pid, launcher)
    app.refresh()

    # Version 2 adds a hidden calculated question.  The phone gets it, but keeps the launcher, so
    # the data the launcher passes does not have the new question
    srv.upload_form(os.path.join(XLSX, "ftr_launched2_v2.xlsx"), "ftr_launched2", pid, launched)
    app.refresh()

    pname = t.unique("l2")
    app.open_form("ftr_launcher2")
    app.fill(pname)
    # the first tap after a page change can be swallowed; tap again if the child has not opened
    for attempt in range(3):
        if d.has(rid="text_label", text=r".*Child name 2"):
            break
        launch = [n for n in d.find(text=r"Launch .*") if n.cls.endswith("Button")]
        if launch:
            d.tap(launch[0])
        time.sleep(6)
    d.wait(rid="text_label", text=r".*Child name 2", timeout=30)
    t.check(pname in app.page_text(), "initial data passed to the launched form")
    app.save_exit_child()
    app.save_exit()

    child = srv.wait_record(t.ident("ftr_launched2"), lambda r: r.get("child_name") == pname)
    t.check(child.get("idstring") == "ID-" + pname,
            f"question added after the launcher was downloaded is submitted ({child.get('idstring')!r})")

    # The phone holds one current record of the launched form, with the server's version
    ident = t.ident("ftr_launched2")
    m = re.search(r"<xform>(?:(?!</xform>).)*<formID>" + re.escape(ident) + r"</formID>(?:(?!</xform>).)*"
                  r"<version>([^<]*)</version>", srv.get("/formList", raw=True), re.S)
    server_version = m.group(1) if m else None
    rows = forms_rows(d, ident)
    current = [r for r in rows if r[1] is None]
    t.check(len(current) == 1 and current[0][0] == server_version,
            f"one current record on the phone with the server's version {server_version} ({rows})")


def forms_rows(d, ident):
    """(version, deleted_date) of each record of a form in the device's forms database
    (pulled to the host; the emulator has no sqlite3)."""
    path = d.sh(f"find /sdcard/Android/data/{ftr.PKG}/ -name forms.db 2>/dev/null").strip().splitlines()
    if not path:
        raise Fail("forms database not found on the device")
    tmp = tempfile.mkdtemp()
    for suffix in ("", "-journal", "-wal"):
        subprocess.run(["adb", "-s", d.serial, "pull", path[0] + suffix, tmp], capture_output=True)
    con = sqlite3.connect(os.path.join(tmp, "forms.db"))
    try:
        return con.execute("select jrVersion, deleted_date from forms where jrFormId = ?", (ident,)).fetchall()
    finally:
        con.close()
