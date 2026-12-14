#!/usr/bin/env python3
"""FieldTask regression runner.

    ftr.py setup --flavour F [--no-build]   boot the emulator, build and install flavour F
    ftr.py run --flavour F [name ...]       run all tests, or the named ones (prefix match)
    ftr.py list                             list tests
    ftr.py login | dump                     log in / print the screen's nodes (installed flavour)

F is "standard" or "max" (fieldTaskMax).  One flavour is installed at a time: they share
content provider authorities, so setup uninstalls the other one (and its data).

Device steps run here, against the emulator only.  Server setup (uploading forms,
creating tasks) is done by Claude through Chrome or MCP and recorded in
state.json; see SKILL.md.  Server checks read /api/v1/data as the test user.
"""
import base64, glob, importlib.util, json, os, re, shlex, subprocess, sys, time, traceback
import urllib.request, urllib.error, urllib.parse
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
REPO = os.path.abspath(os.path.join(ROOT, "..", "..", ".."))
FLAVOURS = {   # name: (gradle flavour, application id)
    "standard": ("standard", "org.smap.smapTask.android"),
    "max": ("fieldTaskMax", "org.smap.smapTask.android.fieldTaskMax"),
}
FLAVOUR = "standard"
PKG = FLAVOURS[FLAVOUR][1]
SPLASH = PKG + "/au.smap.fieldTask.activities.SplashScreenActivity"
OUT = os.path.join(ROOT, "out", FLAVOUR)
AVD = os.environ.get("FT_E2E_AVD", "Pixel_9a")
SDK = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Library/Android/sdk"))


def set_flavour(name):
    global FLAVOUR, PKG, SPLASH, OUT
    if name not in FLAVOURS:
        sys.exit(f"unknown flavour {name!r}: use one of {', '.join(FLAVOURS)}")
    FLAVOUR, PKG = name, FLAVOURS[name][1]
    SPLASH = PKG + "/au.smap.fieldTask.activities.SplashScreenActivity"
    OUT = os.path.join(ROOT, "out", name)


def installed_flavours(serial):
    out = subprocess.run(["adb", "-s", serial, "shell", "pm", "list", "packages", "org.smap.smapTask.android"],
                         capture_output=True, text=True).stdout
    pkgs = {l.split(":", 1)[1].strip() for l in out.splitlines() if l.startswith("package:")}
    return [n for n, (_, p) in FLAVOURS.items() if p in pkgs], pkgs


def boot_emulator():
    """Start the e2e AVD if no emulator is running; returns its serial."""
    def emus():
        out = subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout
        return [l.split()[0] for l in out.splitlines()[1:] if l.startswith("emulator-") and l.strip().endswith("device")]
    if emus():
        return emus()[0]
    print(f"booting {AVD} ...", flush=True)
    subprocess.Popen([os.path.join(SDK, "emulator", "emulator"), "-avd", AVD, "-netdelay", "none", "-netspeed", "full",
                      "-dns-server", "8.8.8.8,1.1.1.1"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                     start_new_session=True)
    for _ in range(90):
        time.sleep(2)
        e = emus()
        if e and subprocess.run(["adb", "-s", e[0], "shell", "getprop", "sys.boot_completed"],
                                capture_output=True, text=True).stdout.strip() == "1":
            return e[0]
    sys.exit("emulator did not boot within 3 minutes")


def setup(build=True):
    ser = boot_emulator()
    gradle, pkg = FLAVOURS[FLAVOUR]
    task = "assemble" + gradle[0].upper() + gradle[1:] + "Debug"
    apk = os.path.join(REPO, "collect_app", "build", "outputs", "apk", gradle, "debug", f"FieldTask5-{gradle}-debug.apk")
    if build:
        print(f"building {task} ...", flush=True)
        r = subprocess.run(["./gradlew", "-q", task], cwd=REPO, capture_output=True, text=True)
        if r.returncode:
            sys.exit("build failed:\n" + (r.stderr or r.stdout)[-3000:])
    if not os.path.exists(apk):
        sys.exit(f"no apk at {apk}; run without --no-build")
    _, pkgs = installed_flavours(ser)
    for other in sorted(pkgs - {pkg}):
        print(f"uninstalling {other} (shares provider authorities with {pkg})", flush=True)
        subprocess.run(["adb", "-s", ser, "uninstall", other], capture_output=True)
    out = subprocess.run(["adb", "-s", ser, "install", "-r", "-d", apk], capture_output=True, text=True).stdout
    if "Success" not in out:
        sys.exit("install failed: " + out[-500:])
    grant_permissions(ser)
    print(f"ready: {FLAVOUR} ({pkg}) on {ser}")


# Classes Gson fills in that are outside au.smap.** (everything in au.smap.** is checked anyway).
# Add one here when a new Gson target appears, together with its keep rule in proguard-rules.txt.
GSON_TARGETS = ["org.javarosa.core.model.SelectChoice", "org.odk.collect.forms.MediaFile"]


def check_mapping(gradle, build=True):
    """Check the R8 mapping of a release build: obfuscation is on, and no smap class or Gson target
    had a class or field renamed (Gson matches JSON keys to field names, so a rename fails silently)."""
    variant = gradle + "Release"
    task = "minify" + variant[0].upper() + variant[1:] + "WithR8"
    if build:
        print(f"building {task} ...", flush=True)
        r = subprocess.run(["./gradlew", "-q", ":collect_app:" + task], cwd=REPO, capture_output=True, text=True)
        if r.returncode:
            sys.exit("build failed:\n" + (r.stderr or r.stdout)[-3000:])
    mapping = os.path.join(REPO, "collect_app", "build", "outputs", "mapping", variant, "mapping.txt")
    if not os.path.exists(mapping):
        sys.exit(f"no R8 mapping at {mapping}; run without --no-build")
    renamed = kept = 0
    problems, seen, cls = [], set(), None
    with open(mapping) as f:
        for line in f:
            m = re.match(r"^(\S+) -> (\S+):$", line)
            if m:
                orig, new = m.groups()
                renamed += orig != new
                kept += orig == new
                watched = (orig.startswith("au.smap.") and "ExternalSynthetic" not in orig) or orig in GSON_TARGETS
                cls = orig if watched else None
                if watched:
                    seen.add(orig)
                    if orig != new:
                        problems.append(f"class {orig} renamed to {new}")
                continue
            if cls:
                fm = re.match(r"^\s+(?!\d)[\w.$\[\]<>]+ ([\w$]+) -> ([\w$]+)$", line)
                if fm and fm.group(1) != fm.group(2):
                    problems.append(f"field {cls}.{fm.group(1)} renamed to {fm.group(2)}")
    print(f"{variant}: {renamed} classes renamed, {kept} kept", flush=True)
    if renamed == 0:
        problems.append("nothing renamed: obfuscation is off (-dontobfuscate in collect_app/proguard-rules.txt?)")
    for c in GSON_TARGETS:
        if c not in seen:
            problems.append(f"{c} not in the mapping (removed by R8?)")
    if not any(c.startswith("au.smap.fieldTask.utilities.KeyValueString") for c in seen):
        problems.append("au.smap.fieldTask.utilities.KeyValueString not in the mapping")
    for p in problems[:40]:
        print("FAIL " + p)
    if problems:
        sys.exit(f"{len(problems)} problem(s)")
    print(f"PASS: obfuscated; {len(seen)} smap/Gson classes keep their class and field names")


PERMISSIONS = ["ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "POST_NOTIFICATIONS"]


def grant_permissions(ser):
    """Grant the runtime permissions the app asks for, so system dialogs do not cover the tests.
    The app's own location disclosure still shows once; App.settle() accepts it."""
    for p in PERMISSIONS:
        subprocess.run(["adb", "-s", ser, "shell", "pm", "grant", PKG, "android.permission." + p], capture_output=True)


def load_env():
    env = {}
    p = os.path.join(ROOT, ".env")
    if os.path.exists(p):
        for line in open(p):
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                env[k.strip()] = v.strip().strip('"')
    env.update({k: v for k, v in os.environ.items() if k.startswith("FT_REG_")})
    for k in ("FT_REG_SERVER", "FT_REG_USER", "FT_REG_PW"):
        if not env.get(k):
            sys.exit(f"{k} not set: add it to {p}")
    return env


def load_state():
    p = os.path.join(ROOT, "state.json")
    return json.load(open(p)) if os.path.exists(p) else {}


class Fail(Exception):
    pass


class Skip(Exception):
    pass


# ---------------------------------------------------------------- device

class Node:
    def __init__(self, e):
        a = e.attrib
        self.text = a.get("text", "")
        self.rid = a.get("resource-id", "").split("/")[-1]
        self.desc = a.get("content-desc", "")
        self.cls = a.get("class", "")
        self.clickable = a.get("clickable") == "true"
        self.checked = a.get("checked") == "true"
        self.enabled = a.get("enabled") == "true"
        m = re.findall(r"\d+", a.get("bounds", "[0,0][0,0]"))
        self.x1, self.y1, self.x2, self.y2 = map(int, m)
        self.cx, self.cy = (self.x1 + self.x2) // 2, (self.y1 + self.y2) // 2
        if a.get("password") == "true" or "password" in self.rid:
            self.text = "***" if self.text else ""

    def __repr__(self):
        return f"<{self.cls.split('.')[-1]} id={self.rid!r} text={self.text!r} desc={self.desc!r} @{self.cx},{self.cy}>"


class Device:
    def __init__(self, serial):
        self.serial = serial

    def adb(self, *args, check=False, timeout=60):
        r = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, text=True, timeout=timeout)
        if check and r.returncode != 0:
            raise Fail(f"adb {' '.join(args)}: {r.stderr.strip()}")
        return r.stdout

    def sh(self, cmd, timeout=60):
        return self.adb("shell", cmd, timeout=timeout)

    # -- screen
    def nodes(self):
        # a dump fails while the screen animates (e.g. the spinning refresh icon), so retry
        for _ in range(6):
            out = self.sh("rm -f /sdcard/ftr.xml; uiautomator dump /sdcard/ftr.xml >/dev/null 2>&1; cat /sdcard/ftr.xml")
            i = out.find("<?xml")
            if i >= 0:
                try:
                    return [Node(e) for e in ET.fromstring(out[i:]).iter("node")]
                except ET.ParseError:
                    pass
            time.sleep(1)
        return []

    def find(self, text=None, rid=None, desc=None, nodes=None):
        """All nodes matching every given regex (text/desc are full-match, case-insensitive)."""
        res = []
        for n in nodes if nodes is not None else self.nodes():
            if text is not None and not re.fullmatch(text, n.text, re.I | re.S):
                continue
            if rid is not None and not re.fullmatch(rid, n.rid):
                continue
            if desc is not None and not re.fullmatch(desc, n.desc, re.I | re.S):
                continue
            res.append(n)
        return res

    def has(self, **kw):
        return bool(self.find(**kw))

    def texts(self, nodes=None):
        return [n.text for n in (nodes if nodes is not None else self.nodes()) if n.text]

    def wait(self, timeout=20, gone=False, **kw):
        end = time.time() + timeout
        while time.time() < end:
            found = self.find(**kw)
            if bool(found) != gone:
                return found[0] if found else True
            self.dismiss_anr()
            time.sleep(1)
        raise Fail(f"timed out waiting for {'absence of ' if gone else ''}{kw}")

    def dismiss_anr(self):
        """A slow cold start (e.g. just after install) can raise "isn't responding"; keep waiting."""
        ns = self.nodes()
        if any("isn't responding" in (n.text or "") for n in ns):
            w = self.find(nodes=ns, text="Wait")
            if w:
                self.tap(w[0])

    def wait_any(self, options, timeout=20):
        """options: {label: kwargs}.  Returns (label, node) of the first that appears."""
        end = time.time() + timeout
        while time.time() < end:
            ns = self.nodes()
            for label, kw in options.items():
                f = self.find(nodes=ns, **kw)
                if f:
                    return label, f[0]
            time.sleep(1)
        raise Fail(f"timed out waiting for any of {list(options)}")

    def tap(self, node=None, x=None, y=None, **kw):
        if node is None and x is None:
            node = self.wait(**kw)
        if node is not None:
            x, y = node.cx, node.cy
        self.sh(f"input tap {x} {y}")
        time.sleep(0.8)

    def tap_if(self, **kw):
        f = self.find(**kw)
        if f:
            self.tap(f[0])
        return bool(f)

    def type(self, s):
        # adb input text: %s is a space, shell metacharacters need escaping
        esc = "".join("%s" if c == " " else ("\\" + c if c in "()<>|;&*\\~\"'`$!?#[]{}" else c) for c in s)
        self.sh("input text " + shlex.quote(esc))
        time.sleep(0.5)

    def clear_field(self, n=40):
        self.sh("input keyevent KEYCODE_MOVE_END")
        self.sh("input keyevent " + " ".join(["KEYCODE_DEL"] * n))

    def set_field(self, node, value):
        self.tap(node)
        self.clear_field(max(40, len(node.text) + 5))
        self.type(value)

    def key(self, k):
        self.sh(f"input keyevent {k}")
        time.sleep(0.6)

    def back(self):
        self.key("KEYCODE_BACK")

    def hide_keyboard(self):
        if "mInputShown=true" in self.sh("dumpsys input_method | grep mInputShown"):
            self.back()

    def swipe(self, x1, y1, x2, y2, ms=300):
        self.sh(f"input swipe {x1} {y1} {x2} {y2} {ms}")
        time.sleep(1)

    def size(self):
        m = re.search(r"(\d+)x(\d+)", self.sh("wm size"))
        return int(m.group(1)), int(m.group(2))

    def next_page(self):
        """Swipe forward one question page, clear of both edges (edge = back gesture)."""
        w, h = self.size()
        self.swipe(int(w * 0.8), int(h * 0.45), int(w * 0.2), int(h * 0.45))

    def scroll_down(self):
        w, h = self.size()
        self.swipe(w // 2, int(h * 0.7), w // 2, int(h * 0.3))

    def screenshot(self, path):
        with open(path, "wb") as f:
            f.write(subprocess.run(["adb", "-s", self.serial, "exec-out", "screencap", "-p"],
                                   capture_output=True).stdout)

    def activity(self):
        out = self.sh("dumpsys activity activities | grep topResumedActivity")
        m = re.search(r"\{[^ ]+ [^ ]+ ([^ ]+)", out)
        return m.group(1).split("/")[-1] if m else ""

    # -- app
    def launch(self):
        self.sh(f"am force-stop {PKG}")
        self.sh(f"am start -n {SPLASH}")
        time.sleep(4)

    def run_as(self, cmd):
        return self.sh(f"run-as {PKG} {cmd}")

    def prefs_file(self):
        meta = self.run_as(f"cat /data/data/{PKG}/shared_prefs/meta.xml")
        m = re.search(r'name="current_project_id">([^<]*)<', meta)
        return f"general_prefs{m.group(1)}.xml" if m else None

    def pref(self, name):
        f = self.prefs_file()
        if not f:
            return None
        x = self.run_as(f"cat /data/data/{PKG}/shared_prefs/{f}")
        m = re.search(rf'name="{re.escape(name)}"(?: value="([^"]*)"\s*/>|>([^<]*)<)', x)
        return (m.group(1) if m.group(1) is not None else m.group(2)) if m else None

    def geo(self, lat, lon):
        subprocess.run(["adb", "-s", self.serial, "emu", "geo", "fix", str(lon), str(lat)], capture_output=True)

    def network(self, on):
        self.sh("svc wifi " + ("enable" if on else "disable"))
        self.sh("svc data " + ("enable" if on else "disable"))
        time.sleep(3)


# ---------------------------------------------------------------- server

class Server:
    def __init__(self, env):
        self.base = env["FT_REG_SERVER"].rstrip("/")
        self.auth = "Basic " + base64.b64encode(f"{env['FT_REG_USER']}:{env['FT_REG_PW']}".encode()).decode()

    def get(self, path, raw=False):
        req = urllib.request.Request(self.base + path, headers={"Authorization": self.auth})
        with urllib.request.urlopen(req, timeout=60) as r:
            body = r.read().decode()
        return body if raw else json.loads(body)

    def data(self, ident, form=None, **params):
        """Records of a survey as a list of dicts (/api/v1/data, newest last)."""
        q = {"form": form} if form else {}
        q.update(params)
        res = self.get(f"/api/v1/data/{ident}" + ("?" + urllib.parse.urlencode(q) if q else ""))
        return res.get("data", res) if isinstance(res, dict) else res

    def wait_record(self, ident, pred, timeout=90, **params):
        """Poll until a record matching pred exists; results are applied asynchronously."""
        end = time.time() + timeout
        while time.time() < end:
            try:
                for rec in self.data(ident, **params):
                    if pred(rec):
                        return rec
            except urllib.error.HTTPError:
                pass
            time.sleep(5)
        raise Fail(f"no matching record in {ident} after {timeout}s")

    def form_names(self):
        return re.findall(r"<name>([^<]*)</name>", self.get("/formList", raw=True))

    def upload_form(self, xlsx_path, template_name, project_id, s_id=None):
        """Upload an XLSForm as the test user; with s_id the survey is replaced, keeping its ident,
        as a new version.  Returns the server's reply."""
        boundary = "----ftr" + str(int(time.time() * 1000))
        fields = {"templateName": template_name, "groupsurvey": "", "projectId": str(project_id),
                  "surveyId": str(s_id) if s_id else "", "action": "replace" if s_id else "add"}
        body = b""
        for k, v in fields.items():
            body += (f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n").encode()
        with open(xlsx_path, "rb") as fh:
            data = fh.read()
        body += (f"--{boundary}\r\nContent-Disposition: form-data; name=\"tname\"; "
                 f"filename=\"{template_name}.xlsx\"\r\nContent-Type: application/vnd.openxmlformats-"
                 f"officedocument.spreadsheetml.sheet\r\n\r\n").encode() + data + f"\r\n--{boundary}--\r\n".encode()
        req = urllib.request.Request(self.base + "/api/v1/misc/upload/surveytemplate", data=body, method="POST",
                                     headers={"Authorization": self.auth, "X-Requested-With": "XMLHttpRequest",
                                              "Content-Type": f"multipart/form-data; boundary={boundary}"})
        with urllib.request.urlopen(req, timeout=120) as r:
            return r.read().decode()


# ---------------------------------------------------------------- app flows shared by tests

class App:
    """Higher level FieldTask actions."""

    def __init__(self, dev, env):
        self.d, self.env = dev, env

    def dismiss_dialogs(self):
        for _ in range(4):
            ns = self.d.nodes()
            hit = False
            for label in ("Allow", "While using the app", "Only this time", "OK", "Dismiss", "Not now"):
                f = self.d.find(text=label, nodes=ns)
                if f and f[0].clickable or (f and f[0].rid.startswith("button")):
                    self.d.tap(f[0]); hit = True; break
            if not hit:
                return

    def at_main(self):
        return self.d.activity() == "au.smap.fieldTask.activities.SmapMain" or \
            self.d.activity().endswith(".SmapMain")

    def ensure_logged_in(self):
        """Launch; log in as the test user if the login screen shows or a different server/user is set."""
        d, env = self.d, self.env
        want_server, want_user = env["FT_REG_SERVER"], env["FT_REG_USER"]
        if d.pref("server_url") != want_server or d.pref("username") != want_user:
            self.force_login_screen()
        d.launch()
        label, _ = d.wait_any({"login": {"rid": "btn_login"}, "main": {"rid": "menu_gettasks"},
                               "dialog": {"rid": "message|alertTitle|permission_.*"},
                               "perm": {"text": "(?i).*location.*permission.*|allow.*"}}, timeout=90)
        if label == "login":
            self.login()
        else:
            self.settle()

    def force_login_screen(self):
        f = self.d.prefs_file()
        if f:
            p = f"/data/data/{PKG}/shared_prefs/{f}"
            # force_token is pushed by the previous server's organisation; it locks the
            # login screen to token mode, so clear it when switching server
            self.d.run_as(f"sed -i -e '/name=\"last_login\"/d' "
                          f"-e 's/name=\"force_token\" value=\"true\"/name=\"force_token\" value=\"false\"/' "
                          f"-e 's/name=\"smap_use_token\" value=\"true\"/name=\"smap_use_token\" value=\"false\"/' {p}")
            self.d.sh(f"am force-stop {PKG}")

    def login(self):
        d, env = self.d, self.env
        d.wait(rid="btn_login", timeout=30)
        if d.find(rid="smap_use_token", nodes=None) and d.find(rid="smap_use_token")[0].checked:
            d.tap(rid="smap_use_token")
        d.set_field(d.wait(rid="input_url"), env["FT_REG_SERVER"])
        d.set_field(d.wait(rid="input_username"), env["FT_REG_USER"])
        d.set_field(d.wait(rid="input_password"), env["FT_REG_PW"])
        d.hide_keyboard()
        d.tap(rid="btn_login")
        self.settle(timeout=90)

    def login_token(self, token):
        """Put the device in the state a token login (QR scan) leaves it: use_token on, the token saved,
        no stored password (so it falls back to the flavour default).  The token field is read-only in the app, so the debug build's preferences are
        written directly.  The token is never printed."""
        d, env = self.d, self.env
        f = d.prefs_file()
        path = f"/data/data/{PKG}/shared_prefs/{f}"
        d.sh(f"am force-stop {PKG}")
        x = d.run_as(f"cat {path}")
        x = re.sub(r'\s*<string name="(auth_token|last_login|password)">[^<]*</string>', "", x)
        x = re.sub(r'\s*<(string|boolean) name="(auth_token|last_login|password)"[^>]*/>', "", x)
        x = re.sub(r'<boolean name="(smap_use_token|force_token)" value="[^"]*" />', "", x)
        add = (f'    <boolean name="smap_use_token" value="true" />\n'
               f'    <boolean name="force_token" value="false" />\n'
               f'    <string name="auth_token">{token}</string>\n'
               f'    <string name="last_login">{int(time.time() * 1000)}</string>\n')
        x = x.replace("</map>", add + "</map>")
        subprocess.run(["adb", "-s", d.serial, "exec-in", "run-as", PKG, "sh", "-c", f"cat > {path}"],
                       input=x.encode(), check=True)
        d.launch()
        self.settle(timeout=120)

    def settle(self, timeout=60):
        """Close the post-login refresh result and permission dialogs until the main toolbar shows.
        Returns the lines of any refresh result dialog seen."""
        d = self.d
        lines = []
        end = time.time() + timeout
        while time.time() < end:
            ns = d.nodes()
            if d.find(rid="menu_gettasks", nodes=ns):
                return lines
            msg = d.find(rid="message", nodes=ns)
            if msg and d.find(text="Refresh Task List", nodes=ns):
                lines = [l.strip() for l in msg[0].text.splitlines() if l.strip()]
            # "Accept" is the location disclosure tracking flavours show; "Wait" answers an ANR prompt
            btn = d.find(text="(?i)ok|accept|allow|while using the app|only this time|dismiss|not now|wait", nodes=ns)
            btn = [b for b in btn if b.clickable or b.rid.startswith("button")]
            if btn:
                d.tap(btn[0])
                continue
            time.sleep(2)
        raise Fail("main screen did not appear: " + "; ".join(d.texts()[:6]))

    def refresh(self, timeout=60):
        """Tap refresh, wait for the result dialog, return its lines and close it.
        Returns [] when nothing changed: no dialog is shown then."""
        d = self.d
        if not d.find(rid="menu_gettasks"):
            self.settle()                      # a result dialog from an earlier or automatic refresh
        d.tap(rid="menu_gettasks")
        end = time.time() + timeout
        while time.time() < end:
            ns = d.nodes()
            msg = d.find(rid="message", nodes=ns)
            ok = d.find(text="OK", nodes=ns)
            if msg and ok:
                lines = [l.strip() for l in msg[0].text.splitlines() if l.strip()]
                d.tap(ok[0])
                return lines
            time.sleep(2)
        return []

    def close_search(self):
        """Close an open toolbar search box (and its keyboard) without leaving the screen."""
        d = self.d
        for _ in range(2):
            if not d.has(rid="search_src_text"):
                return
            d.back()
            time.sleep(1)

    def tab(self, name):
        """Main screen tab: Tasks, Forms or Map."""
        self.d.tap(text=f"(?i){name}(\\(\\d+\\))?")

    def find_form_row(self, name):
        """Look for a form in the Forms tab, scrolling down then up.  Scrolling stops when the
        list stops moving, because a downward swipe at the top would start a pull-to-refresh."""
        d = self.d
        self.tab("Forms")
        w, h = d.size()
        pat = re.escape(name) + r"( \(v:\d+\))?"
        for y1, y2 in ((0.7, 0.3), (0.3, 0.7)):
            last = None
            for _ in range(10):
                ns = d.nodes()
                f = d.find(text=pat, rid="toptext", nodes=ns)
                if f:
                    return f[0]
                rows = [n.text for n in d.find(rid="toptext", nodes=ns)]
                if rows == last:
                    break
                last = rows
                d.swipe(w // 2, int(h * y1), w // 2, int(h * y2))
        return None

    def open_form(self, name):
        d = self.d
        for attempt in range(2):
            row = self.find_form_row(name)
            if row is None:                          # a newly uploaded form needs a refresh first
                self.refresh()
                row = self.find_form_row(name)
            if row is None:
                raise Fail(f"form {name!r} not in the Forms tab")
            time.sleep(1)                            # let a scroll fling stop, then use fresh bounds
            row = self.find_form_row(name) or row
            d.tap(row)
            opts = {"q": {"rid": "questionholder|odk_view_container|text_container"},
                    "end": {"rid": "save_exit_button|finalize"},
                    "recover": {"text": "Discard"}}   # a form left open by an earlier failed test
            label, node = d.wait_any(opts, timeout=90)
            if label == "recover":
                d.tap(node)
                del opts["recover"]
                d.wait_any(opts, timeout=90)
            if d.has(text=re.escape(name)):          # the toolbar shows the form's title
                return
            self.discard_form()                      # the tap landed on a neighbouring row
        raise Fail(f"opening {name!r} opened another form")

    def answer_text(self, value, index=0):
        """Type into the index-th editable field on the current page."""
        d = self.d
        end = time.time() + 60                 # page drawing, or online lookups ("Please wait") after Next
        while True:
            fields = [n for n in d.nodes() if n.cls.endswith("EditText")]
            if len(fields) > index or time.time() > end:
                break
            time.sleep(1)
        if len(fields) <= index:
            raise Fail("no text field on page")
        # the emulator sometimes drops typed characters; read the field back and retype
        for _ in range(3):
            d.set_field(fields[index], value)
            time.sleep(0.5)
            fields = [n for n in d.nodes() if n.cls.endswith("EditText")]
            if len(fields) > index and fields[index].text == value:
                break
        d.hide_keyboard()

    def next(self):
        self.d.tap(rid="form_forward_button")
        time.sleep(1.5)

    def select(self, label):
        self.d.tap(text=re.escape(label))

    def label(self):
        """Question label(s) on the current page."""
        return [n.text for n in self.d.find(rid="text_label") if n.cls.endswith("TextView")]

    def page_text(self):
        return "\n".join(self.d.texts())

    def fill(self, *steps):
        """Answer one question per page: a str is typed, ("select", label) taps a choice,
        None just moves on.  Moves to the next page after each step."""
        for st in steps:
            if isinstance(st, tuple) and st[0] == "select":
                self.select(st[1])
            elif isinstance(st, str):
                self.answer_text(st)
            self.next()

    def save_exit(self):
        d = self.d
        self.to_end()
        d.tap(rid="save_exit_button")
        end = time.time() + 90   # saving reruns online lookups
        while time.time() < end:     # the activity reported mid-transition can still be the form
            time.sleep(2)
            if self.at_main() or d.has(rid="menu_gettasks"):
                return
        raise Fail("form did not close after save: " + "; ".join(d.texts()[:6]))

    def server_task(self, srv, form_ident, record_uuid=None, timeout=120):
        """Wait until the server has a task for the test user on form_ident (optionally updating
        record_uuid); returns it from /surveyKPI/myassignments."""
        end = time.time() + timeout
        while time.time() < end:
            for a in srv.get("/surveyKPI/myassignments").get("data", []):
                tk = a.get("task", {})
                if tk.get("form_id") == form_ident and (record_uuid is None or tk.get("update_id") == record_uuid):
                    return a
            time.sleep(5)
        raise Fail(f"no task on {form_ident} for {record_uuid} after {timeout}s")

    def open_task(self, title_re, must_contain, tries=6):
        """Refresh until a task whose title matches title_re and whose first page shows
        must_contain is downloaded, and open it.  Other matching tasks are closed unchanged."""
        d = self.d
        for _ in range(tries):
            self.refresh()
            self.tab("Tasks")
            for i in range(len(d.find(rid="toptext", text=title_re))):
                rows = d.find(rid="toptext", text=title_re)
                if i >= len(rows):
                    break
                d.tap(rows[i])
                d.wait(rid="text_label", timeout=60)
                if must_contain in self.page_text():
                    return
                self.discard_form()
                self.tab("Tasks")
            time.sleep(10)
        raise Fail(f"task {title_re!r} showing {must_contain!r} never downloaded")

    def save_exit_child(self):
        """Save a launched (child) form; the launching form shows again."""
        self.to_end()
        self.d.tap(rid="save_exit_button")
        time.sleep(4)

    def submit(self, form, *steps):
        """Open a form, answer it, save and exit (auto-send uploads it)."""
        self.open_form(form)
        self.fill(*steps)
        self.save_exit()

    def to_end(self, max_pages=40):
        d = self.d
        for _ in range(max_pages):
            ns = d.nodes()
            if d.find(rid="save_exit_button|finalize", nodes=ns):
                return
            nxt = d.find(rid="form_forward_button", nodes=ns)
            if not nxt:
                raise Fail("no Next button: " + "; ".join(d.texts(ns)[:6]))
            d.tap(nxt[0])
        raise Fail("did not reach the end of the form")

    def finalize(self):
        d = self.d
        self.to_end()
        if not d.tap_if(rid="finalize"):
            d.tap(rid="save_exit_button")
        time.sleep(3)
        # any constraint/required message ends the test
        if d.find(text="(?i).*(required|constraint|invalid).*"):
            raise Fail("form did not finalize: " + "; ".join(d.texts()[:5]))

    def discard_form(self):
        d = self.d
        for _ in range(4):
            d.back()
            if d.tap_if(text="(?i)discard.*|ignore changes|exit without saving"):
                time.sleep(2)
                return
            if self.at_main():
                return


# ---------------------------------------------------------------- framework

class T:
    """Context passed to each test."""

    def __init__(self, name, dev, srv, app, env, state):
        self.name, self.d, self.srv, self.app, self.env, self.state = name, dev, srv, app, env, state
        self.notes = []

    def check(self, cond, msg):
        if not cond:
            raise Fail(msg)
        self.notes.append("ok: " + msg)

    def log(self, msg):
        print(f"    {msg}", flush=True)
        self.notes.append(msg)

    def ident(self, form):
        s = self.state.get("forms", {}).get(form)
        if not s:
            raise Fail(f"form {form!r} not in state.json: upload it first (see SKILL.md)")
        return s["ident"]

    def unique(self, prefix="ftr"):
        return f"{prefix}{int(time.time())}"


def discover():
    sys.path.insert(0, HERE)
    tdir = os.path.join(ROOT, "tests")
    sys.path.insert(0, tdir)            # tests share steps through tests/_*.py
    tests = []
    for fn in sorted(os.listdir(tdir)):
        if fn.endswith(".py") and not fn.startswith("_"):
            spec = importlib.util.spec_from_file_location(fn[:-3], os.path.join(tdir, fn))
            m = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(m)
            tests.append((fn[:-3], m))
    return tests


def serial():
    s = os.environ.get("FT_E2E_SERIAL")
    if s:
        return s
    devs = [l.split()[0] for l in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:]
            if l.strip().endswith("device")]
    emus = [x for x in devs if x.startswith("emulator-")]
    if not emus:
        sys.exit("no emulator running (physical devices are never used)")
    return emus[0]


def main():
    sys.modules.setdefault("ftr", sys.modules[__name__])   # tests import ftr; share its classes
    args = sys.argv[1:] or ["list"]
    flavour = os.environ.get("FT_REG_FLAVOUR")
    if "--flavour" in args:
        i = args.index("--flavour")
        flavour = args[i + 1] if i + 1 < len(args) else None
        del args[i:i + 2]
    build = "--no-build" not in args
    args = [a for a in args if a != "--no-build"]
    cmd = args[0]
    if cmd == "setup":
        if not flavour:
            sys.exit("setup needs --flavour standard|max")
        set_flavour(flavour)
        setup(build)
        return
    if cmd == "mapping":
        if len(args) < 2:
            sys.exit("mapping needs a gradle flavour, e.g. mapping meqa")
        check_mapping(args[1], build)
        return
    tests = discover()
    if cmd == "list":
        for n, m in tests:
            print(f"{n:28} {m.CATEGORY:22} {(m.__doc__ or '').strip().splitlines()[0]}")
        return
    env = load_env()
    dev = Device(serial())
    if not dev.serial.startswith("emulator-"):
        sys.exit("refusing to run on a physical device")
    inst, _ = installed_flavours(dev.serial)
    if cmd == "run" and not flavour:
        sys.exit("run needs --flavour standard|max (each run tests one flavour)")
    flavour = flavour or (inst[0] if len(inst) == 1 else None)
    if not flavour or inst != [flavour]:
        sys.exit(f"installed: {inst or 'none'}; run: scripts/ftr.py setup --flavour {flavour or 'standard|max'}")
    set_flavour(flavour)
    grant_permissions(dev.serial)
    srv, app = Server(env), App(dev, env)
    if cmd == "dump":
        for n in dev.nodes():
            if n.text or n.desc or n.rid:
                print(n)
        print("activity:", dev.activity())
        return
    if cmd == "login":
        app.ensure_logged_in()
        print("logged in, activity", dev.activity())
        return
    if cmd != "run":
        sys.exit(__doc__)
    want = args[1:]
    sel = [(n, m) for n, m in tests if not want or any(n.startswith(w) or n.split("_", 1)[-1].startswith(w) for w in want)]
    os.makedirs(OUT, exist_ok=True)
    state = load_state()
    results = []
    for name, m in sel:
        print(f"== {name}: {(m.__doc__ or '').strip().splitlines()[0]}", flush=True)
        t = T(name, dev, srv, app, env, state)
        t.flavour = FLAVOUR
        t0 = time.time()
        try:
            if not getattr(m, "SKIP_LOGIN", False):
                app.ensure_logged_in()
            m.run(t)
            res = "PASS"
            detail = ""
        except Skip as e:
            res, detail = "SKIP", str(e)
        except Fail as e:
            res, detail = "FAIL", str(e)
        except Exception as e:
            res, detail = "ERROR", f"{type(e).__name__}: {e}"
            traceback.print_exc()
        if res in ("FAIL", "ERROR"):
            shot = os.path.join(OUT, f"{name}.png")
            try:
                dev.screenshot(shot)
                detail += f"  [screen: {shot}; activity {dev.activity()}]"
            except Exception:
                pass
            try:
                app.discard_form()
            except Exception:
                pass
        dt = int(time.time() - t0)
        print(f"   {res} ({dt}s) {detail}", flush=True)
        results.append((name, m.CATEGORY, res, dt, detail))
    print(f"\nflavour: {FLAVOUR} ({PKG})")
    print("\n| test | category | result | s | detail |\n|---|---|---|---|---|")
    for r in results:
        print("| " + " | ".join(str(x) for x in r) + " |")
    json.dump([dict(zip(("test", "category", "result", "secs", "detail"), r), flavour=FLAVOUR) for r in results],
              open(os.path.join(OUT, "results.json"), "w"), indent=1)
    sys.exit(0 if all(r[2] in ("PASS", "SKIP") for r in results) else 1)


if __name__ == "__main__":
    main()
