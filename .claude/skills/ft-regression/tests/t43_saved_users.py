"""Saved users list (Gson JSON) keeps the field names key/value and allows an offline login."""
import json
import re
import subprocess
import time

from ftr import Fail, PKG

CATEGORY = "login"


def _edit_prefs(d, fn):
    """Rewrite the app's general prefs with fn(xml) while the app is stopped."""
    f = d.prefs_file()
    path = f"/data/data/{PKG}/shared_prefs/{f}"
    d.sh(f"am force-stop {PKG}")
    x = d.run_as(f"cat {path}")
    subprocess.run(["adb", "-s", d.serial, "exec-in", "run-as", PKG, "sh", "-c", f"cat > {path}"],
                   input=fn(x).encode(), check=True)


def _offline_login(t, password):
    """Type the test user and password on the login screen with the network off.
    Returns True if the main screen opens."""
    d, app, env = t.d, t.app, t.env
    app.force_login_screen()
    d.launch()
    d.wait(rid="btn_login", timeout=30)
    d.set_field(d.wait(rid="input_url"), env["FT_REG_SERVER"])
    d.set_field(d.wait(rid="input_username"), env["FT_REG_USER"])
    d.set_field(d.wait(rid="input_password"), password)
    d.hide_keyboard()
    d.tap(rid="btn_login")
    # refused: the online attempt fails, the button is enabled again and the login screen stays
    start = time.time()
    while time.time() - start < 40:
        ns = d.nodes()
        if d.find(rid="menu_gettasks", nodes=ns) or app.at_main():
            return True
        btn = d.find(rid="btn_login", nodes=ns)
        if btn and btn[0].enabled and not d.find(rid="progressBar", nodes=ns) and time.time() - start > 5:
            return False
        time.sleep(1)
    raise Fail("login screen neither refused nor opened the main screen")


def run(t):
    d, app, env = t.d, t.app, t.env

    # 1. An online login writes the user to the saved users list.  The list is Gson JSON of
    #    KeyValueString; if R8 renamed its fields the keys would not be "key"/"value", and lists
    #    saved by earlier versions would no longer parse.  (The password is never printed.)
    app.force_login_screen()
    d.launch()
    app.login()
    raw = d.pref("saved_users")
    t.check(bool(raw), "saved_users written by an online login")
    raw = raw.replace("&quot;", '"').replace("&amp;", "&")
    try:
        users = json.loads(raw)
    except ValueError:
        raise Fail("saved_users is not JSON")
    t.check(isinstance(users, list) and all(isinstance(u, dict) for u in users), "saved_users is a list of objects")
    t.check(all(set(u) == {"key", "value"} for u in users),
            "saved_users keeps the field names key/value (not renamed by R8)")
    t.check(any(u.get("key") == env["FT_REG_USER"] for u in users), "test user is in saved_users")

    # 2. Make the saved list the only way in: the current user and password in the prefs belong
    #    to someone else, so an offline login can only succeed by reading saved_users back.
    def other_user(x):
        x = re.sub(r'(<string name="username">)[^<]*(</string>)', r"\1ftr_other_user\2", x)
        x = re.sub(r'\s*<string name="password">[^<]*</string>', "", x)
        return x
    _edit_prefs(d, other_user)
    t.check(d.pref("username") == "ftr_other_user", "prefs now hold a different user")

    d.network(False)
    try:
        t.check(not _offline_login(t, env["FT_REG_PW"] + "x"), "offline login with a wrong password is refused")
        t.check(_offline_login(t, env["FT_REG_PW"]), "offline login succeeds from the saved users list")
        t.check(d.pref("username") == env["FT_REG_USER"], "offline login set the user name")
    finally:
        d.network(True)
        # the offline login does not store the password; log in online so later tests can refresh
        app.force_login_screen()
        d.launch()
        app.login()
