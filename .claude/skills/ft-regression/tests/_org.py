"""Steps shared by the organisation tests (files starting with _ are not run)."""
import time

HOME_ORG = "Smap"          # the organisation holding the FieldTask Tests project
OTHER_ORG = "OPP"          # another organisation the test user belongs to; it offers the user no forms


def switch(t, org):
    """Settings > Form management > Organization > org, then back to the main screen."""
    d, app = t.d, t.app
    app.settle(timeout=240)
    d.tap(desc="More options")
    d.tap(text="Settings")
    d.tap(text="Form management")
    d.tap(text="Organization")
    d.tap(text=org)
    time.sleep(2)
    d.back()
    d.back()
    app.settle(timeout=240)          # the refresh after a switch downloads the new organisation's forms


def server_org(t):
    return t.srv.get("/surveyKPI/myassignments?orgs=true").get("current_org")


def wait_server_org(t, org, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        if server_org(t) == org:
            return True
        time.sleep(3)
    return False


def form_rows(t, timeout=60, want_empty=None):
    """Forms tab rows once the post-switch refresh has finished."""
    d, app = t.d, t.app
    end = time.time() + timeout
    rows = []
    while time.time() < end:
        app.tab("Forms")
        rows = [n.text for n in d.find(rid="toptext")]
        if want_empty is None or (not rows) == want_empty:
            break
        time.sleep(3)
    return rows


def check_switch(t):
    """Switch to OTHER_ORG and back; the server and the device follow each time."""
    try:
        switch(t, OTHER_ORG)
        t.check(wait_server_org(t, OTHER_ORG), f"server current organisation is {OTHER_ORG} ({server_org(t)})")
        rows = form_rows(t, want_empty=True)
        t.check(not rows, f"{HOME_ORG} forms removed from the device ({rows[:3]})")
    finally:
        switch(t, HOME_ORG)
    t.check(wait_server_org(t, HOME_ORG), f"server current organisation back to {HOME_ORG}")
    rows = form_rows(t, want_empty=False)
    t.check(any(r.startswith("ftr_") for r in rows), f"{HOME_ORG} forms back on the device ({rows[:3]})")
