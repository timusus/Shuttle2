#!/usr/bin/env bash
# Runs scripts/health-status against recorded Sentry response shapes behind a fake HTTP opener and a temp git
# repo; no network, Keychain or gh.
set -euo pipefail
python3 -I - "$(cd "$(dirname "$0")" && pwd)/health-status" <<'PY'
import contextlib, email.message, importlib.machinery, importlib.util, io, json, os, subprocess, sys, tempfile
import threading, time, urllib.error, urllib.parse, urllib.request, urllib.response
from datetime import datetime, timezone
from pathlib import Path

sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("health_status", sys.argv[1])
hs = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
loader.exec_module(hs)

NOW = datetime(2026, 11, 28, 1, 0, tzinfo=timezone.utc)
PKG = "com.simplecityapps.shuttle"
IDS = {"android": "11", "ios": "22"}
TOKEN = "tok-never-printed"
UPLOAD_TOKEN = "upload-tok-never-printed"
NO_TOKEN = "No Sentry token that can read crash data"
REPO = "timusus/Shuttle2"
GH = f"https://github.com/{REPO}/issues"
checks, bad = 0, []


def check(name, got, want):
    global checks
    checks += 1
    if got != want:
        bad.append(f"{name}: got {got!r}, want {want!r}")


def sessions(users, rate, count=None):
    count = users * 3 if count is None else count
    return {"groups": [{"by": {}, "totals": {"crash_free_rate(user)": rate, "count_unique(user)": users,
                                             "sum(session)": count}}]}


def issue(short_id, users, title="boom", first="2026-11-27T20:14:00.123456Z", annotations=()):
    # userCount spans every release; filtered is the queried one.
    return {"shortId": short_id, "title": title, "userCount": users + 100, "filtered": {"userCount": users},
            "firstSeen": first, "annotations": list(annotations),
            "permalink": f"https://org.sentry.io/issues/{short_id}/?project=1"}


def releases(*builds):
    return [{"version": f"{PKG}@{b}"} for b in builds]


def recorded(**override):
    data = {
        "android": {"releases": releases("2026.11.19+26111901"), "sessions": sessions(1840, 0.9931), "issues": []},
        "ios": {"releases": [{"version": f"{PKG}.dev@2026.11.20+26112001"}, *releases("2026.11.20+26112001")],
                "sessions": sessions(310, 0.9987), "issues": []},
    }
    for platform, parts in override.items():
        data[platform].update(parts)
    return data


requests = []


class FakeOpener:
    """A part is a body, an HTTP status, raw bytes, an exception, or a function of the query returning one.
    A token in `refused` gets that status for everything."""

    def __init__(self, data, refused):
        self.data, self.refused = data, refused

    def open(self, req, timeout=None):
        url = urllib.parse.urlsplit(req.full_url)
        query = urllib.parse.parse_qs(url.query)
        requests.append((req.get_method(), url.netloc, url.path, query, timeout))
        sent = req.get_header("Authorization").removeprefix("Bearer ")
        assert sent in (TOKEN, UPLOAD_TOKEN)
        if sent in self.refused:
            raise urllib.error.HTTPError(req.full_url, self.refused[sent], "secret detail", {}, None)
        part = url.path.rstrip("/").rsplit("/", 1)[-1]
        if part.removeprefix("s2-") in IDS:
            platform = part.removeprefix("s2-")
            body = self.data[platform].get("project", {"id": IDS[platform]})
        else:
            platform = next(p for p, i in IDS.items() if query["project"] == [i])
            body = self.data[platform][part]
        if callable(body):
            body = body(query)
        if isinstance(body, Exception):
            raise body
        if isinstance(body, int):
            raise urllib.error.HTTPError(req.full_url, body, "secret detail", {}, None)
        if part in ("sessions", "issues"):
            assert ".dev" not in query["query"][0]
        return io.BytesIO(body if isinstance(body, bytes) else json.dumps(body).encode())


gh_issues, gh_calls = [], []
secrets, asked = {"SENTRY_READ_TOKEN": TOKEN}, []
real_run, real_opener = hs.run, hs.OPENER


def fake_run(cmd, timeout):
    if cmd[0] == "secret":
        assert cmd[1:3] == ["get", "shuttle2"]
        asked.append(cmd[3])
        if cmd[3] not in secrets:
            raise subprocess.CalledProcessError(1, cmd, stderr="secret detail")
        return secrets[cmd[3]] + "\n"
    if cmd[:3] == ["gh", "repo", "view"]:
        return json.dumps({"nameWithOwner": REPO})
    if cmd[0] == "gh":
        gh_calls.append(cmd)
        term = cmd[cmd.index("--search") + 1].strip('"')
        return json.dumps([dict(i, url=f"{GH}/{i['number']}") for i in gh_issues if term in i["title"]])
    return real_run(cmd, timeout)


hs.run = fake_run


def invoke(data, argv=("--json",), refused={}):
    hs.OPENER = FakeOpener(data, refused)
    asked.clear()
    out, err = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = hs.main(list(argv), now=NOW)
    printed_text = out.getvalue() + err.getvalue()
    check("token never printed", TOKEN in printed_text or UPLOAD_TOKEN in printed_text, False)
    return code, out.getvalue(), err.getvalue()


def printed(data, **kwargs):
    code, out, err = invoke(data, **kwargs)
    check("exit 0", (code, err), (0, ""))
    return json.loads(out)


def entry_of(data, platform):
    return next(e for e in printed(data)["platforms"] if e["platform"] == platform)


def git(*args):
    env = dict(os.environ, GIT_CONFIG_GLOBAL="/dev/null", GIT_CONFIG_NOSYSTEM="1", GIT_AUTHOR_NAME="t",
               GIT_AUTHOR_EMAIL="t@example.invalid", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.invalid")
    subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, env=env)


def commit(message):
    git("commit", "--allow-empty", "--no-verify", "-m", message)


ANDROID = {"platform": "android", "status": "ok", "release": "2026.11.19", "users": 1840, "crash_free_users": 0.9931,
           "new_groups": []}
IOS = {"platform": "ios", "status": "ok", "release": "2026.11.20", "users": 310, "crash_free_users": 0.9987,
       "new_groups": []}


def failed(platform, reason):
    return {"platform": platform, "status": "error", "reason": reason, "users": None, "crash_free_users": None,
            "new_groups": []}


def quiet(reason):
    return {"platform": "ios", "status": "no_data", "release": "2026.11.20", "users": None, "crash_free_users": None,
            "reason": reason, "new_groups": []}


def report_of(*platforms):
    return {"generated_at": "2026-11-28T01:00:00Z", "window_hours": 24, "platforms": list(platforms)}


UNTOKENED = report_of(failed("android", NO_TOKEN), failed("ios", NO_TOKEN))


with tempfile.TemporaryDirectory() as tmp:
    repo = Path(tmp) / "repo"
    repo.mkdir()
    git("init", "-q")
    commit("fix: before the release\n\nFixes ANDROID-OLD")
    git("tag", "v26111501")
    git("tag", "v26111901")
    git("tag", "ios/v26112001")
    # Neither is a release tag, though both would sort first.
    git("tag", "android/v26120101")
    git("tag", "v1.0.10")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    hs.ROOT = repo

    check("both healthy", printed(recorded()), report_of(ANDROID, IOS))
    check("the read token is enough", asked, ["SENTRY_READ_TOKEN"])
    check("every request is a bounded GET to Sentry",
          {(m, host, t) for m, host, _, _, t in requests}, {("GET", "sentry.io", 15)})
    check("the org's two projects", {p for _, _, p, _, _ in requests if "/projects/" in p},
          {"/api/0/projects/shuttle2/s2-android/", "/api/0/projects/shuttle2/s2-ios/"})
    queried = {(q["project"][0], q["query"][0]) for _, _, path, q, _ in requests if path.endswith("/releases/")}
    check("an ios tag is never Android's, nor the reverse", queried, {("11", "2026.11.19"), ("22", "2026.11.20")})
    sent = [q for _, _, path, q, _ in requests if path.endswith("/sessions/") and q["project"] == ["22"]][0]
    check("sessions query", (sent["query"], sent["statsPeriod"], sent["field"]),
          ([f"release:[{PKG}@2026.11.20+26112001]"], ["24h"],
           ["crash_free_rate(user)", "count_unique(user)", "sum(session)"]))
    check("no groups, no gh", gh_calls, [])

    secrets = {"SENTRY_AUTH_TOKEN": UPLOAD_TOKEN}
    check("falls back to the auth token", printed(recorded()), report_of(ANDROID, IOS))
    check("asked in order", asked, ["SENTRY_READ_TOKEN", "SENTRY_AUTH_TOKEN"])
    secrets = {"SENTRY_READ_TOKEN": TOKEN, "SENTRY_AUTH_TOKEN": UPLOAD_TOKEN}
    for status in (401, 403):
        check(f"read token refused {status}, auth token answers",
              printed(recorded(), refused={TOKEN: status}), report_of(ANDROID, IOS))
        check(f"both tokens refused {status}",
              printed(recorded(), refused={TOKEN: status, UPLOAD_TOKEN: status}), UNTOKENED)
    secrets = {"SENTRY_AUTH_TOKEN": UPLOAD_TOKEN}
    check("the only token is refused", printed(recorded(), refused={UPLOAD_TOKEN: 403}), UNTOKENED)
    secrets = {}
    requests.clear()
    check("no token at all", (printed(recorded()), requests), (UNTOKENED, []))
    _, out, _ = invoke(recorded(), argv=())
    check("no token in text", out.splitlines()[1], f"android  error: {NO_TOKEN}")
    secrets = {"SENTRY_READ_TOKEN": TOKEN}

    new = issue("ANDROID-1AB", 12, "IllegalStateException in PlayerService.onStart", "2026-11-27T20:14:00.5Z")
    got = entry_of(recorded(android={"issues": [issue("ANDROID-2", 3), new]}), "android")["new_groups"]
    check("new group with users, most users first", got[0],
          {"id": "ANDROID-1AB", "title": "IllegalStateException in PlayerService.onStart", "users": 12,
           "first_seen": "2026-11-27T20:14:00Z", "url": "https://org.sentry.io/issues/ANDROID-1AB/",
           "issue_url": None, "fixed_on_main": False})
    query = [q for _, _, path, q, _ in requests if path.endswith("/issues/")][-2:]
    check("issue query", sorted(q["query"][0] for q in query)[0].startswith("is:unresolved firstSeen:-24h release:["), True)
    many = [issue(f"ANDROID-N{n}", n) for n in range(1, 13)]
    got = entry_of(recorded(android={"issues": many}), "android")["new_groups"]
    check("at most ten", [g["users"] for g in got], list(range(12, 2, -1)))

    jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl"
    for name, title, want in [
        ("email", "bad a.b+c@example.com end", "bad <email> end"),
        ("bracketed email", "from <a.b@example.com>:", "from <email>:"),
        ("url userinfo and query", "GET https://u:pw@h.test/p?key=abc failed", "GET https://h.test/p failed"),
        ("url password with / @ ?", "at postgres://bob:p/a@s?w@db.test/x failed", "at postgres://db.test/x failed"),
        ("dashed uuid", "user 123e4567-e89b-12d3-a456-426614174000 gone", "user <id> gone"),
        ("dashless uuid", "user 123e4567e89b12d3a456426614174000 gone", "user <id> gone"),
        ("long run", "key AbCdEfGhIjKlMnOpQrStUvWx rejected", "key <id> rejected"),
        ("long run with hyphens", "key abcde-fghij-klmno-pqrst rejected", "key <id> rejected"),
        ("long run of digits and letters", "device a1b2c3d4e5f6a7b8c9d0 x", "device <id> x"),
        ("jwt", f"token {jwt} expired", "token <token> expired"),
        ("jwt with short parts", "got eyJh.eyJz.c2ln", "got <token>"),
        ("bearer", "header Bearer abc.def+ghi/jk= refused", "header Bearer <token> refused"),
        ("bare key=value", "sentry_key=abc123 rejected", "sentry_key=<redacted> rejected"),
        ("query without scheme", "path /v1/x?token=s3cr3t&u=bob", "path /v1/x?token=<redacted>&u=<redacted>"),
        ("quoted value", "password='hunter two' bad", "password=<redacted> bad"),
        ("mac home", "ENOENT /Users/janedoe/Library/x", "ENOENT /Users/<user>/Library/x"),
        ("linux home", "open /home/janedoe failed", "open /home/<user> failed"),
        ("windows home with space", r"open C:\Users\Jane Doe\app.log", r"open C:\Users\<user>\app.log"),
        ("ipv4", "connect to 192.168.50.131:443 failed.", "connect to <ip>:443 failed."),
        ("ipv4 ending a sentence", "peer 10.0.0.1.", "peer <ip>."),
        ("long class and constant names kept",
         "ForegroundServiceStartNotAllowedException: FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK in SQLiteConstraintException",
         "ForegroundServiceStartNotAllowedException: FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK in SQLiteConstraintException"),
    ]:
        check(f"scrub {name}", hs.scrub(title), want)
    check("200 character cap", hs.scrub("word " * 100), ("word " * 40)[:200])
    check("cap length", len(hs.scrub("word " * 100)), 200)
    began = time.monotonic()
    for hostile in ("a" * 5000 + "1", "A" * 5000 + "1", "Aa" * 2500 + "1"):
        hs.scrub(hostile)
    check("long runs scrub quickly", time.monotonic() - began < 2, True)
    check("a word across the input cut is dropped whole", hs.scrub("k=" + "v" * 1990 + " bob@example.com tail"),
          "k=<redacted>")

    commit("fix(android): stop the crash\n\nFixes ANDROID-AA. Fixed ANDROID-OLDER")
    commit("fix(android): another\n\nCloses: #77\nRefs #91, timusus/houston#32\nresolves timusus/houston#33\n"
           "investigate ANDROID-CC\nprefix #34 hotfixes #35\nFixes #919")
    commit("not on main yet\n\nFixes ANDROID-LOCAL")
    git("update-ref", "refs/remotes/origin/main", "HEAD~1")
    gh_issues[:] = [
        {"number": n, "title": f"android: crash {s}", "body": "", "state": "OPEN", "closedAt": None}
        for n, s in [(77, "ANDROID-BB"), (32, "ANDROID-CC"), (33, "ANDROID-DD"), (34, "ANDROID-FF"), (91, "ANDROID-A")]
    ]
    linked = issue("ANDROID-EE", 1, annotations=[{"displayName": "#77", "url": f"{GH}/77"}])
    ids = ["ANDROID-AA", "ANDROID-BB", "ANDROID-CC", "ANDROID-DD", "ANDROID-FF", "ANDROID-OLD", "ANDROID-A",
           "ANDROID-LOCAL"]
    claimed = [issue(i, 20 - n) for n, i in enumerate(ids)] + [linked]
    gh_calls.clear()
    got = entry_of(recorded(android={"issues": claimed}), "android")["new_groups"]
    check("fixed on main only when a commit claims it",
          {g["id"]: g["fixed_on_main"] for g in got},
          {"ANDROID-AA": True, "ANDROID-BB": True, "ANDROID-CC": False, "ANDROID-DD": False, "ANDROID-FF": False,
           "ANDROID-OLD": False, "ANDROID-A": False, "ANDROID-LOCAL": False, "ANDROID-EE": True})
    check("issue urls",
          {g["id"]: g["issue_url"] for g in got if g["id"] in ("ANDROID-AA", "ANDROID-BB", "ANDROID-A", "ANDROID-EE")},
          {"ANDROID-AA": None, "ANDROID-BB": f"{GH}/77", "ANDROID-A": f"{GH}/91", "ANDROID-EE": f"{GH}/77"})
    check("gh for every group Sentry does not link",
          sorted(c[c.index("--search") + 1].strip('"') for c in gh_calls), sorted(ids))

    def owned(number, state, closed=None, title="crash S2-ANDROID-7", comments=()):
        return {"number": number, "title": title, "body": None, "state": state, "closedAt": closed,
                "comments": [{"body": c} for c in comments]}

    for name, found, want in [
        ("open beats closed", [owned(1, "CLOSED", "2026-11-20T00:00:00Z"), owned(2, "OPEN")], 2),
        ("else the latest close", [owned(1, "CLOSED", "2026-11-20T00:00:00Z"),
                                   owned(2, "CLOSED", "2026-11-21T00:00:00Z")], 2),
        ("named in a comment", [owned(3, "OPEN", title="crash", comments=["see S2-ANDROID-7"])], 3),
        ("a longer id is another group", [owned(4, "OPEN", title="crash S2-ANDROID-7A")], None),
    ]:
        gh_issues[:] = [dict(i, title=i["title"]) for i in found]
        hs.run = lambda cmd, timeout: json.dumps([dict(i, url=f"{GH}/{i['number']}") for i in gh_issues])
        check(f"owning issue: {name}", (hs.github_issue("S2-ANDROID-7") or (None,))[0], want)
    hs.run = fake_run
    gh_issues[:] = [{"number": 91, "title": "android: crash ANDROID-A", "body": "", "state": "OPEN", "closedAt": None}]

    elsewhere = issue("ANDROID-ZZ", 1, annotations=[{"url": "https://github.com/timusus/houston/issues/77"}])
    got = entry_of(recorded(android={"issues": [elsewhere]}), "android")["new_groups"]
    check("another repo's link is not ours", [(g["issue_url"], g["fixed_on_main"]) for g in got], [(None, False)])

    def no_repo(cmd, timeout):
        if cmd[:3] == ["gh", "repo", "view"]:
            raise subprocess.CalledProcessError(1, cmd)
        return fake_run(cmd, timeout)

    hs.run = no_repo
    got = entry_of(recorded(android={"issues": [linked]}), "android")
    check("no repo name costs the annotation only", (got["status"], got["new_groups"][0]["issue_url"]), ("ok", None))
    hs.run = fake_run

    for name, error in [("timeout", subprocess.TimeoutExpired("gh", 15)), ("odd error", RuntimeError("detail"))]:
        def failing_gh(cmd, timeout):
            if cmd[0] == "gh" and "--search" in cmd and "ANDROID-BB" in cmd[cmd.index("--search") + 1]:
                raise error
            return fake_run(cmd, timeout)

        gh_issues[:] = [{"number": 91, "title": "android: crash ANDROID-A", "body": "", "state": "OPEN",
                         "closedAt": None}]
        hs.run = failing_gh
        got = entry_of(recorded(android={"issues": [issue("ANDROID-AA", 3), issue("ANDROID-BB", 2),
                                                    issue("ANDROID-A", 1)]}), "android")["new_groups"]
        check(f"gh {name} costs one link only", [(g["issue_url"], g["fixed_on_main"]) for g in got],
              [(None, True), (None, False), (f"{GH}/91", False)])
    hs.run = lambda cmd, timeout: '[{"title": "ANDROID-BB"}]' if cmd[0] == "gh" else fake_run(cmd, timeout)
    got = entry_of(recorded(android={"issues": [issue("ANDROID-BB", 2)]}), "android")
    check("gh odd shape", (got["status"], got["new_groups"][0]["issue_url"]), ("ok", None))
    hs.run = fake_run

    check("no sessions is not zero", printed(recorded(ios={"sessions": sessions(0, None)})),
          report_of(ANDROID, quiet("no sessions in the window")))
    check("empty session groups", printed(recorded(ios={"sessions": {"groups": []}})),
          report_of(ANDROID, quiet("no sessions in the window")))
    check("release unknown to Sentry", printed(recorded(ios={"releases": [], "sessions": 500})),
          report_of(ANDROID, quiet("release unknown to Sentry")))
    check("a real zero stays zero", printed(recorded(ios={"sessions": sessions(0, None, count=4)})),
          report_of(ANDROID, dict(IOS, users=0, crash_free_users=None)))
    got = entry_of(recorded(ios={"sessions": sessions(0, None), "issues": [issue("IOS-1", 1)]}), "ios")
    check("no sessions still lists groups", [g["id"] for g in got["new_groups"]], ["IOS-1"])
    code, out, _ = invoke(recorded(android={"sessions": 500}, ios={"sessions": sessions(0, None)}), argv=())
    check("no_data alone exits 0; text", (code, out.splitlines()),
          (0, ["Crash health, last 24h", "android  error: HTTPError 500",
               "ios      2026.11.20: no data (no sessions in the window), 0 new groups"]))

    timed = TimeoutError("secret detail")
    for name, parts, reason in [
        ("401", {"project": 401}, NO_TOKEN),
        ("403 on sessions", {"sessions": 403}, NO_TOKEN),
        ("429", {"sessions": 429}, "HTTPError 429"),
        ("503 on releases", {"releases": 503}, "HTTPError 503"),
        ("500 on issues", {"issues": 500}, "HTTPError 500"),
        ("URLError", {"sessions": urllib.error.URLError("https://secret.test")}, "URLError"),
        ("socket timeout", {"releases": timed}, "TimeoutError"),
        ("malformed JSON", {"sessions": b"<html>secret detail"}, "JSONDecodeError"),
        ("wrong sessions shape", {"sessions": {"detail": "x"}}, "KeyError"),
        ("wrong releases shape", {"releases": {"detail": "x"}}, "unexpected response shape"),
        ("wrong issues shape", {"issues": {}}, "unexpected response shape"),
    ]:
        check(f"{name} is an error entry", printed(recorded(android=parts)),
              report_of(failed("android", reason), IOS))

    code, out, err = invoke(recorded(android={"project": 500}, ios={"releases": 429}))
    check("all erroring", (code, out, err),
          (1, "", "health-status: Sentry answered for no platform (android: HTTPError 500; ios: HTTPError 429)\n"))

    path = os.environ["PATH"]
    os.environ["PATH"] = str(Path(tmp) / "no-bin")
    hs.run = real_run
    code, out, err = invoke(recorded())
    check("secret binary missing", (code, out, err), (1, "", "health-status: failed (FileNotFoundError)\n"))
    os.environ["PATH"] = path
    hs.run = fake_run

    # A hanging platform and a hanging gh must both give way to the run's deadline.
    release_hang = threading.Event()
    hs.DEADLINE = 1.5

    def hang(query):
        release_hang.wait(20)
        return 500

    began = time.monotonic()
    check("deadline", printed(recorded(ios={"sessions": hang})), report_of(ANDROID, failed("ios", "timed out")))
    check("deadline is wall clock", time.monotonic() - began < 8, True)

    def hanging_gh(cmd, timeout):
        if cmd[0] == "gh":
            release_hang.wait(20)
        return fake_run(cmd, timeout)

    hs.run = hanging_gh
    got = entry_of(recorded(android={"issues": [issue("ANDROID-AA", 2)]}), "android")
    check("slow gh keeps the answer",
          (got["status"], [(g["fixed_on_main"], g["issue_url"]) for g in got["new_groups"]]), ("ok", [(True, None)]))
    release_hang.set()
    hs.run, hs.DEADLINE = fake_run, 90

    both = threading.Barrier(2, timeout=5)

    def meet(platform):
        def project(query):
            both.wait()
            return {"id": IDS[platform]}
        return project

    check("platforms run concurrently",
          printed(recorded(android={"project": meet("android")}, ios={"project": meet("ios")})),
          report_of(ANDROID, IOS))

    redirected = []

    class Redirecting(urllib.request.HTTPSHandler):
        def https_open(self, req):
            redirected.append(req.full_url)
            headers = email.message.Message()
            headers["Location"] = "https://elsewhere.invalid/"
            response = urllib.response.addinfourl(io.BytesIO(b""), headers, req.full_url, 302)
            response.msg = "Found"
            return response

    hs.OPENER = hs.make_opener(Redirecting())
    try:
        hs.sentry_get("/x/", TOKEN)
        status = None
    except urllib.error.HTTPError as e:
        status = e.code
    check("redirect not followed", (status, redirected), (302, [f"{hs.BASE}/x/"]))
    check("the live opener refuses redirects", any(isinstance(h, hs.NoRedirect) for h in real_opener.handlers), True)

    # Which of the newest tags is reported, and where its fixes are counted from.
    for tag in ("ios/v26112101", "ios/v26112301"):
        commit(f"chore: release {tag}")
        git("tag", tag)
    git("tag", "ios/v26111001", "v26111501")
    commit("fix(ios): after every tag\n\nFixes IOS-NEW")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    # IOS-MID is fixed after the oldest candidate's tag and before the newer ones.
    git("tag", "-f", "ios/v26112001", "v26111501")
    versions = ["2026.11.23", "2026.11.21", "2026.11.20"]

    def ios_users(*counts, **extra):
        by = dict(zip(versions, counts))

        def listed(query):
            version = query["query"][0]
            return releases(f"{version}+1") if by.get(version) is not None else []

        def found(query):
            users = next(u for v, u in by.items() if f"@{v}+" in query["query"][0])
            return sessions(users, 1.0)

        return recorded(ios=dict(extra, releases=listed, sessions=found))

    for name, counts, want in [
        ("newest with ten users", (10, 500, 900), ("2026.11.23", 10, "ok")),
        ("skips a tag not on sale yet", (9, 10, 900), ("2026.11.21", 10, "ok")),
        ("unreleased newest", (None, None, 19), ("2026.11.20", 19, "ok")),
        ("none has ten, most users", (2, 9, 7), ("2026.11.21", 9, "ok")),
        ("tie goes to the newest", (None, 4, 4), ("2026.11.21", 4, "ok")),
        ("none has sessions", (0, 0, None), ("2026.11.23", None, "no_data")),
    ]:
        got = entry_of(ios_users(*counts), "ios")
        check(f"ios {name}", (got["release"], got["users"], got["status"]), want)
    asked_versions = {q["query"][0] for _, _, path, q, _ in requests
                      if path.endswith("/releases/") and q["project"] == ["22"]}
    check("only the newest three tags", "2026.11.10" in asked_versions, False)

    def fixed(*counts):
        got = entry_of(ios_users(*counts, issues=[issue("IOS-MID", 1), issue("IOS-NEW", 1)]), "ios")
        return {g["id"]: g["fixed_on_main"] for g in got["new_groups"]}

    git("tag", "-f", "ios/v26112001", "ios/v26112101~1")
    commit("fix(ios): mid\n\nFixes IOS-MID")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    git("tag", "-f", "ios/v26112101", "HEAD")
    git("tag", "-f", "ios/v26112301", "HEAD")
    check("counted from the reported release's tag", fixed(None, None, 50), {"IOS-MID": True, "IOS-NEW": True})
    check("not from before it", fixed(None, 50, 50), {"IOS-MID": False, "IOS-NEW": False})

    # The live release is a hotfix, tagged on a branch that left main before BEFORE was fixed there.
    commit("fix: shared by both\n\nFixes ANDROID-BEFORE")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    git("checkout", "-q", "-b", "hotfix")
    commit("fix: only in the hotfix\n\nFixes ANDROID-HOTFIX")
    # A cherry-pick that needed its conflicts resolved keeps the subject, not the patch.
    commit("fix: picked into the hotfix\n\nFixes ANDROID-PICKED\n\n(cherry picked from commit 0000000)")
    git("tag", "v26112501")
    git("checkout", "-q", "-")
    commit("fix: picked into the hotfix\n\nFixes ANDROID-PICKED")
    commit("fix: only on main\n\nFixes ANDROID-MAIN")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    ids = ["ANDROID-MAIN", "ANDROID-HOTFIX", "ANDROID-PICKED", "ANDROID-BEFORE"]
    got = entry_of(recorded(android={"releases": releases("2026.11.25+1"),
                                     "issues": [issue(i, 9 - n) for n, i in enumerate(ids)]}), "android")
    check("off-main release: only what main has and it lacks",
          (got["release"], {g["id"]: g["fixed_on_main"] for g in got["new_groups"]}),
          ("2026.11.25", {"ANDROID-MAIN": True, "ANDROID-HOTFIX": False, "ANDROID-PICKED": False,
                          "ANDROID-BEFORE": False}))
    git("tag", "-d", "v26112501")

    git("update-ref", "-d", "refs/remotes/origin/main")
    got =entry_of(recorded(android={"issues": [issue("ANDROID-AA", 1)]}), "android")["new_groups"]
    check("no origin/main is unknown", [g["fixed_on_main"] for g in got], [None])
    _, out, _ = invoke(recorded(android={"issues": [issue("ANDROID-AA", 1)]}), argv=())
    check("text says unknown", out.splitlines()[1].endswith("(top ANDROID-AA, 1 users; fixes on main unknown)"), True)

    hs.ROOT = Path(tmp) / "no-repo"
    code, out, err = invoke(recorded())
    check("git failing", (code, out, err), (1, "", "health-status: Sentry answered for no platform "
          "(android: CalledProcessError; ios: CalledProcessError)\n"))

    repo = Path(tmp) / "untagged"
    repo.mkdir()
    git("init", "-q")
    hs.ROOT = repo
    code, out, err = invoke(recorded())
    check("no tags at all", (code, out, err),
          (1, "", "health-status: Sentry answered for no platform (android: no release tag; ios: no release tag)\n"))

for line in bad:
    print("FAIL", line)
print("health-status test:", "FAIL" if bad else f"ok ({checks} checks)")
sys.exit(1 if bad else 0)
PY
