"""Server menu settings shape the main menu: ODK style items and the admin menu follow the server."""
import re

CATEGORY = "server-pushed settings"
ODK_ITEMS = ["Start new form", "Download form", "Ready to send", "Delete form"]


def run(t):
    d, app = t.d, t.app
    app.refresh()
    st = t.srv.get("/surveyKPI/myassignments")["settings"]
    app.tab("Tasks")
    d.tap(desc="More options")
    d.wait(text="History", timeout=10)
    items = d.texts()
    shown = [i for i in ODK_ITEMS if i in items]
    if st.get("ft_odk_style_menus"):
        t.check(shown == ODK_ITEMS, f"ODK style menu items shown ({shown})")
    else:
        t.check(not shown, f"ODK style menu items hidden ({shown})")
    admin = any(re.fullmatch(r"(?i)admin settings|admin preferences", i) for i in items)
    t.check(admin == bool(st.get("ft_admin_menu")), f"admin menu {'shown' if admin else 'hidden'}")
    if st.get("ft_odk_style_menus"):
        d.tap(text="Ready to send")
        d.wait(text=r"(?i)ready to send|send selected|no forms", timeout=20)
        t.check(not app.at_main(), "Ready to send opens the send screen")
        d.back()
    else:
        d.back()
