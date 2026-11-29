"""Changing organisation also works when the device logged in with a token."""
from ftr import Skip
from _org import check_switch

CATEGORY = "organisation"


def run(t):
    token = t.env.get("FT_REG_TOKEN")
    if not token:
        raise Skip("no FT_REG_TOKEN (an app token for the test user) in .env")
    app = t.app
    try:
        app.login_token(token)
        check_switch(t)
    finally:
        app.force_login_screen()            # later tests log in with the password again
        app.ensure_logged_in()
