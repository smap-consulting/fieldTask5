---
name: ft-regression
description: Run the FieldTask regression tests - Smap features exercised on the emulator against the dev server, with results checked on the server. Use when asked to run FieldTask regression tests, check Smap features still work in FieldTask, or add a regression test. Each run tests one flavour, standard or max (fieldTaskMax). Invoke with the flavour and optional test names e.g. "ft-regression max t04 t05".
---

# FieldTask regression tests

Each test drives the real app on the **emulator** and checks the result on the **dev server**
(`https://dev.smap.com.au`, project "FieldTask Tests"), logged in as the test user. They are not
unit tests: they catch merge regressions where smap behaviour is silently lost.

## Files

| Path | What |
|---|---|
| `.env` | `FT_REG_SERVER`, `FT_REG_USER`, `FT_REG_PW`, `FT_REG_PROJECT`. Gitignored. Never print, commit or copy the password |
| `scripts/ftr.py` | Runner and helpers: `Device` (adb + uiautomator), `Server` (`/api/v1/data` as the test user), `App` (login, refresh, open/fill/save forms) |
| `tests/tNN_*.py` | One test each: `CATEGORY`, a one-line docstring, `run(t)` |
| `forms/forms.py` | Test XLSForms as data; `forms/*.csv` are their attachments |
| `scripts/make_forms.py` | Writes `forms/xlsx/*.xlsx` (run with `.venv/bin/python`, which has openpyxl) |
| `state.json` | Uploaded form idents, task group ids. Written during setup |
| `out/<flavour>/` | Screenshot per failed test, `results.json` |

## Running

Each run tests **one flavour**: `standard` or `max` (fieldTaskMax). Use the one the user names; if
they do not say, ask. Run the two as separate runs and report them separately.

```bash
cd .claude/skills/ft-regression
python3 scripts/ftr.py setup --flavour max      # boot emulator, build, install (add --no-build to reuse the apk)
python3 scripts/ftr.py run --flavour max         # all, or: run --flavour max t04 t05
python3 scripts/ftr.py list
```

Only one flavour can be installed at a time (they share content provider authorities), so `setup`
uninstalls the other one, with its data, and grants the location and notification permissions.
`run` refuses if the installed flavour is not the one asked for. Rebuild with `setup` (without
`--no-build`) whenever the code has changed since the apk was built.

The runner only uses an `emulator-*` device; a phone on USB is never touched. Each test logs in
first if needed. A full run takes about 17 minutes. Report the flavour and the final table; for each
failure give the assertion and look at `out/<flavour>/<test>.png`.

Flavour differences the tests know about: max shows a location disclosure (accepted by
`App.settle()`) and tracks the user; standard never tracks, so t12 skips there.

To look at a screen while writing a test: `python3 scripts/ftr.py dump` (password fields are masked).

## Tests

Round 1 (t01-t13): one test per category.  Round 2 (t14-t20): smap-specific behaviour.
Round 3 (t21-t27): online `lookup()` / `lookup_choices()` against a CSV and another form's data.

| Test | Category | Checks |
|---|---|---|
| t01 | login | user/password login, `last_login` written, server and user saved |
| t02 | refresh | every refresh line succeeds, all offered forms listed |
| t03 | submission | text, integer, select, calculate reach the server |
| t04 | tasks | task rule fires on submission, task downloads prepopulated, completes, uploads, leaves the list |
| t05 | update existing record | update task opens the record's data; submit replaces it, no duplicate |
| t06 | sub-forms | launcher opens child with initial data; server links child and parent |
| t07 | remote lookup | `lookup()` against another survey's data |
| t08 | offline reference data | `pulldata()` from an attached CSV with network off |
| t09 | smap widgets | chart drawn; geocompound map opens |
| t10 | location capture | geopoint from emulator GPS stored as a point |
| t11 | server-pushed settings | hide-on-device form withheld; password policy and menu style applied |
| t12 | location tracking | max: server setting turns tracking on, trail points recorded while the GPS moves, sent and cleared on refresh. Standard: skips (never tracks) |
| t13 | history | sent instance listed in History |
| t14 | location capture | `background-geopoint` records the device position, unseen, when its trigger changes |
| t15 | offline reference data | `pulldata('linked_<survey>')` reads another survey's submitted data offline after refresh |
| t16 | remote lookup | `search('linked_<survey>', 'matches', ...)` builds choices from submitted records, filtered |
| t17 | tasks | swipe a task, give a reason, reject; after refresh the server no longer assigns it |
| t18 | notes | Add Comment text uploads as the record's Survey Notes |
| t19 | server-pushed settings | `ft_delete_submitted` decides whether a sent instance's files stay on the device |
| t20 | update existing record | a case moves new → open → closed through two rule-created update tasks; one record, same `_thread`, no task after closing |
| t21 | remote lookup | `lookup('ftr_stock', col, key, ${q})`: value from a CSV attached to the form, read on the server |
| t22 | remote lookup | `lookup()` with a filter expression (`#{col}`, `${q}`, `cast`) on the CSV; reruns when `${q}` changes |
| t23 | remote lookup | `lookup(..., 'sum'/'count', 'matches')` aggregates over CSV rows |
| t24 | remote lookup | `lookup_choices('ftr_stock', 'matches', ...)` choice list from CSV rows |
| t25 | remote lookup | `lookup(..., 'count'/'sum', 'startswith')` over `ftr_submit` records submitted moments before, no refresh |
| t26 | remote lookup | `lookup()` with a filter expression on `ftr_submit` data |
| t27 | remote lookup | `lookup_choices('linked_...', 'startswith', ...)` lists exactly the matching records |

Not covered (cannot run on the emulator or needs other setup): NFC, push notifications, QR login,
changing organisation.

## Server setup

Done once; redo only if the forms are deleted or changed. Needs Chrome logged in to the dev server
as an administrator (ask the user to log in; never type their password).

**Uploading forms.** `make_forms.py` skips a form whose `{ident:...}` placeholder is not in
`state.json` yet, so upload in two passes (first everything it writes, then `ftr_launcher`,
`ftr_lookup`, `ftr_linked` and `ftr_online_linked`). In Chrome on `/app/fieldManager/surveyManagement.html` with the project selected:

1. `find` the hidden file input (`#file`) and `file_upload` the xlsx files to it (several at once).
2. In `javascript_tool`, POST each with jQuery (a plain `fetch` gets 403):
   ```js
   for (const f of [...document.getElementById('file').files]) {
     const fd = new FormData(); fd.append('templateName', f.name.replace('.xlsx',''));
     fd.append('tname', f, f.name); fd.append('groupsurvey',''); fd.append('surveyId','');
     fd.append('projectId', globals.gCurrentProject); fd.append('action','add');   // 'replace' + surveyId to update
     await new Promise(ok => $.ajax({url:'/surveyKPI/upload/surveytemplate', type:'POST', data:fd,
       dataType:'json', cache:false, contentType:false, processData:false, success:ok, error:ok}));
   }
   ```
3. Record idents: `/api/v1/data` as the test user lists `id`, `id_string`, `title`; write them to
   `state.json` under `forms`.

**CSV attachments**: `forms/ftr_fruit.csv` to `ftr_pulldata`, `forms/ftr_stock.csv` to `ftr_online_csv`. Upload each the same way, POSTing field
`file` to `/surveyKPI/upload/media?survey_id=<s_id>`.

**Hide on device** (`ftr_hidden`): on `/edit.html?id=<s_id>` click `#m_settings` first (this fills
the settings fields; saving without it blanks the form name), then tick `#hide_on_device` and call
`globals.model.save_settings()`.

**Task rules**, on `/app/tasks/taskManagement.html`, POST `settings=<rule json>` to
`/surveyKPI/assignments/addSurvey/<project id>`:
- `ftr tasks`: source `ftr_task_src`, target `ftr_task`, `prepopulate:true`, no `filter`.
- `ftr cases`: source and target `ftr_case`, `update_results:true`,
  `filter:{advanced:"${stage} = 'new'"}`.
- `ftr cases2`: source and target `ftr_case2`, `update_results:true`,
  `filter:{advanced:"${stage} != 'closed'"}`.
- Both: `user_id:-2, assign_data:'${assignee}', add_future:true`. Leave `filter` out rather than
  sending an empty `advanced` - an empty one stops the rule firing.
Record the returned `tg_id`s in `state.json`. Update a rule with `/updatetaskgroup/<pid>/<tg_id>`.

## Writing a test

```python
"""One line saying what is proved."""
CATEGORY = "tasks"

def run(t):                       # t.d Device, t.app App, t.srv Server, t.env, t.state
    name = t.unique("x")          # unique value so the record can be found on the server
    t.app.submit("ftr_submit", name, "21", ("select", "Green"))   # one step per page
    rec = t.srv.wait_record(t.ident("ftr_submit"), lambda r: r.get("name") == name)
    t.check(rec["colour"] == "green", "select saved")              # raises Fail with the message
```
Raise `ftr.Skip("why")` when a precondition on the server is missing. Check results on the server
whenever possible, not just on screen. Add the form to `forms/forms.py` with an `ftr_` name.

## Gotchas

- Emulator DNS can break after the host changes network (`Unable to resolve host`); `setup` boots
  with `-dns-server`. If it happens, `adb -s <serial> emu kill` and run `setup` again.
- A previous server can leave `force_token=true`, which locks the login screen to token mode;
  `App.force_login_screen()` clears it.
- After login an automatic refresh dialog covers the toolbar; `App.settle()` closes it.
- Results are applied asynchronously: always poll with `wait_record`.
- Online lookups answer in the background; `tests/_online.py` polls the result note. Shared test steps go in `tests/_*.py` (not run as tests).
- Expression lookups rerun on a `${q}` change only through smap javarosa's string-literal trigger scan (`XPathConditional`); t22 fails if a javarosa upgrade drops it.
- Child links (`parent_key`) are filled by the server only after the parent arrives.
- The first tap after a page change is sometimes swallowed; retry taps that must open something.
- The emulator can drop typed characters; `App.answer_text` reads the field back and retypes.
- A cold start just after install can raise "isn't responding"; `Device.wait` taps Wait.
- `ft_send_location` (tracking) and other device settings come from the organisation, see
  `/surveyKPI/myassignments` → `settings`. It is on for the test organisation. Whether the device
  tracks also depends on the flavour's `LocationRegister`: standard forces it off. The trail can only
  be read on the server by an analyst, so after t12 on max check it in Chrome:
  `/surveyKPI/userList` gives the user id, then `/surveyKPI/usertrail/trail?userId=<id>&startDate=<epoch ms>&endDate=<epoch ms>`;
  points are Web Mercator metres (x/6378137 rad = longitude).
