#!/usr/bin/env python3
"""Write the test XLSForms to forms/xlsx/.

    .venv/bin/python scripts/make_forms.py [form ...]

"{ident:<form>}" placeholders are filled from state.json; a form whose placeholder
is not yet known is skipped with a message, so upload its dependency first.
"""
import json, os, re, sys

import openpyxl

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "forms"))
from forms import FORMS  # noqa: E402


def fill(v, idents, missing):
    def rep(m):
        f = m.group(1)
        if f in idents:
            return idents[f]
        missing.add(f)
        return m.group(0)
    return re.sub(r"\{ident:([a-z_0-9]+)\}", rep, v) if isinstance(v, str) else v


def sheet(wb, title, rows, idents, missing):
    ws = wb.create_sheet(title)
    cols = []
    for r in rows:
        for k in r:
            if k not in cols:
                cols.append(k)
    ws.append(cols)
    for r in rows:
        ws.append([fill(r.get(c, ""), idents, missing) for c in cols])


def main():
    state_p = os.path.join(ROOT, "state.json")
    state = json.load(open(state_p)) if os.path.exists(state_p) else {}
    idents = {k: v["ident"] for k, v in state.get("forms", {}).items()}
    out = os.path.join(ROOT, "forms", "xlsx")
    os.makedirs(out, exist_ok=True)
    names = sys.argv[1:] or list(FORMS)
    for name in names:
        f = FORMS[name]
        missing = set()
        wb = openpyxl.Workbook()
        wb.remove(wb.active)
        sheet(wb, "survey", f["survey"], idents, missing)
        if f.get("choices"):
            sheet(wb, "choices", f["choices"], idents, missing)
        settings = {"form_title": name}
        settings.update(f.get("settings", {}))
        sheet(wb, "settings", [settings], idents, missing)
        if missing:
            print(f"skip {name}: upload {', '.join(sorted(missing))} first")
            continue
        p = os.path.join(out, f"{name}.xlsx")
        wb.save(p)
        print(p)


if __name__ == "__main__":
    main()
