"""Log in with user name and password; the server accepts it and pushes its settings."""
import time
from ftr import Fail

CATEGORY = "login"
SKIP_LOGIN = True


def run(t):
    d, app = t.d, t.app
    t0 = int(time.time() * 1000)
    app.force_login_screen()
    d.launch()
    d.wait(rid="btn_login", timeout=30)
    app.login()
    t.check(app.at_main(), "main screen shown after login")
    ll = d.pref("last_login")
    t.check(ll and int(ll) >= t0 - 60000, "last_login written by a successful online login")
    t.check(d.pref("server_url") == t.env["FT_REG_SERVER"], "server url saved")
    t.check(d.pref("username") == t.env["FT_REG_USER"], "user name saved")
