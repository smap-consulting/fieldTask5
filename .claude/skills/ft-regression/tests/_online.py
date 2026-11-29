"""Steps shared by the round-3 online lookup tests (files starting with _ are not run)."""
import re
import time

from ftr import Fail


def csv_values(t, item="banana", cat="veg"):
    """Open ftr_online_csv, answer item and category; return the looked-up values on its note."""
    t.app.open_form("ftr_online_csv")
    t.app.fill(item, cat)
    return _note(t, r"CSV qty=(\S*) big=(\S*) total=(\S*) n=(\S*)", ("qty", "big", "total", "n"))


def linked_values(t, prefix, key):
    """Open ftr_online_linked, answer prefix and full name; return the looked-up values."""
    t.app.open_form("ftr_online_linked")
    t.app.fill(prefix, key)
    return _note(t, r"Linked n=(\S*) total=(\S*) colour=(\S*)", ("n", "total", "colour"))


def _note(t, parse_re, keys):
    # online lookups are answered in the background; the note fills in when the server replies
    txt, end = "", time.time() + 60
    while time.time() < end:
        prefix = parse_re.split("=")[0]
        hit = [n.text.strip() for n in t.d.nodes() if n.text and n.text.strip().startswith(prefix)]
        if hit:
            txt = hit[0]
            m = re.fullmatch(parse_re, txt)
            if m and all(m.groups()):
                break
        time.sleep(2)
    t.log(f"note: {txt!r}")
    if "resolve host" in txt or "Failed to connect" in txt:
        raise Fail(f"device could not reach the server: {txt}")
    m = re.fullmatch(parse_re, txt)
    return dict(zip(keys, m.groups())) if m else {k: "" for k in keys}


def choices(t):
    """Move to the select page; return the choice labels offered once the server answers."""
    t.app.next()
    end, found = time.time() + 60, []
    while time.time() < end:
        found = [n.text for n in t.d.find(rid="text_label") if n.cls.endswith("RadioButton")]
        if found:
            break
        time.sleep(2)
    return sorted(found)


def num(v):
    try:
        return float(v)
    except ValueError:
        return None
