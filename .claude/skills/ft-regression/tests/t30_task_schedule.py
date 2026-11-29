"""A rule's start (1 day after the record arrives) and duration (2 hours) are shown on the task row."""
import datetime
import subprocess
from zoneinfo import ZoneInfo
from _tasks import make_task, task_row, reject

CATEGORY = "tasks"


def local(t, utc_text):
    tz = subprocess.run(["adb", "-s", t.d.serial, "shell", "getprop", "persist.sys.timezone"],
                        capture_output=True, text=True).stdout.strip() or "UTC"
    dt = datetime.datetime.strptime(utc_text, "%Y-%m-%d %H:%M").replace(tzinfo=datetime.timezone.utc)
    return dt.astimezone(ZoneInfo(tz))


def run(t):
    ref = t.unique("sc")
    a = make_task(t, "sched", ref)
    start, finish = a["task"]["scheduled_at"], a["task"]["scheduled_finish"]
    s, f = local(t, start), local(t, finish)
    rec = [r for r in t.srv.data(t.ident("ftr_tsrc")) if r.get("ref") == ref][0]
    up = datetime.datetime.fromisoformat(rec["Upload Time"].replace("+00", "+00:00"))
    lag = (s - up).total_seconds() / 3600       # the rule fires when the record is processed
    t.check(23.9 < lag < 24.2, f"task starts 1 day after the record arrives ({start} vs {rec['Upload Time']})")
    t.check(abs((f - s).total_seconds() - 7200) < 60, f"task lasts 2 hours ({start} - {finish})")
    row = task_row(t, ref)
    want = f"{s:%Y-%m-%d %H:%M} - {f:%Y-%m-%d %H:%M}"
    t.check(row["time"] is not None and row["time"].text == want, f"row shows {want} ({row['time'] and row['time'].text!r})")
    reject(t, ref)
