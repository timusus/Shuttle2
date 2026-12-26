#!/usr/bin/env bash
# Runs scripts/release-status against recorded Play and App Store Connect response shapes behind a fake HTTP
# opener and a temp git repo; no network or Keychain.
set -euo pipefail
python3 -I - "$(cd "$(dirname "$0")" && pwd)/release-status" <<'PY'
import contextlib, importlib.machinery, importlib.util, io, json, os, subprocess, sys, tempfile
import urllib.error, urllib.parse
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("release_status", sys.argv[1])
rs = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
loader.exec_module(rs)

NOW = datetime(2026, 11, 28, 1, 0, tzinfo=timezone.utc)
TOKENS = {"androidpublisher.googleapis.com": "play-never-printed", "api.appstoreconnect.apple.com": "asc-never-printed"}
real_asc_token = rs.asc_token
rs.play_token = lambda: TOKENS["androidpublisher.googleapis.com"]
rs.asc_token =lambda: TOKENS["api.appstoreconnect.apple.com"]
checks, bad = 0, []


def check(name, got, want):
    global checks
    checks += 1
    if got != want:
        bad.append(f"{name}: got {got!r}, want {want!r}")


def edit_release(code, status, fraction=None, name=None):
    found = {"name": name, "versionCodes": [str(code)], "status": status}
    if fraction is not None:
        found["userFraction"] = fraction
    return {k: v for k, v in found.items() if v is not None}


def listed(code, state, name):
    return {"releaseName": name, "activeArtifacts": [{"versionCode": code}],
            "releaseLifecycleState": f"RELEASE_LIFECYCLE_STATE_{state}"}


def version(ident, name, state):
    return {"id": ident, "type": "appStoreVersions", "attributes": {"versionString": name, "appStoreState": state}}


BUILDS = {
    "data": [{"id": "b1", "attributes": {"version": "26100601", "processingState": "VALID"},
              "relationships": {"preReleaseVersion": {"data": {"id": "p1"}},
                                "buildBetaDetail": {"data": {"id": "d1"}},
                                "betaAppReviewSubmission": {"data": None}}}],
    "included": [{"type": "preReleaseVersions", "id": "p1", "attributes": {"version": "2026.10.06"}},
                 {"type": "buildBetaDetails", "id": "d1", "attributes": {"externalBuildState": "IN_BETA_TESTING"}}],
}


def recorded(**override):
    data = {
        "edit": {"id": "e1"},
        "tracks": {"tracks": [
            {"track": "internal", "releases": [edit_release(26112001, "completed", name="2026.11.20")]},
            {"track": "production", "releases": [edit_release(26111901, "completed", name="2026.11.19")]}]},
        "releases": {"releases": [listed(26111901, "PUBLISHED", "2026.11.19")]},
        "apps": {"data": [{"id": "other", "attributes": {"bundleId": "com.simplecityapps.shuttle.podcasts"}},
                          {"id": "a1", "attributes": {"bundleId": "com.simplecityapps.shuttle"}}]},
        "appStoreVersions": {"data": [version("v1", "1.0", "READY_FOR_SALE")]},
        "appStoreVersionPhasedRelease": {"data": None},
        "builds": BUILDS,
        "lookup": {"resultCount": 1},
    }
    data.update(override)
    return data


requests = []


class FakeOpener:
    """A part is a body, an HTTP status or an exception; the edit's DELETE answers with nothing."""

    def __init__(self, data):
        self.data = data

    def open(self, req, timeout=None):
        url = urllib.parse.urlsplit(req.full_url)
        method = req.get_method()
        requests.append((method, url.netloc, url.path, timeout))
        token = TOKENS.get(url.netloc)
        assert req.get_header("Authorization") == (f"Bearer {token}" if token else None), url.netloc
        last = url.path.rsplit("/", 1)[-1]
        if method == "DELETE":
            if "delete" in self.data:
                raise urllib.error.HTTPError(req.full_url, self.data["delete"], "secret detail", {}, None)
            return io.BytesIO(b"")
        part = "edit" if last == "edits" else last
        body = self.data[part]
        if isinstance(body, Exception):
            raise body
        if isinstance(body, int):
            raise urllib.error.HTTPError(req.full_url, body, "secret detail", {}, io.BytesIO(b"secret body"))
        return io.BytesIO(json.dumps(body).encode())


def invoke(data, argv=("--json",), now=NOW):
    rs.OPENER = FakeOpener(data)
    requests.clear()
    out, err = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = rs.main(list(argv), now=now)
    text = out.getvalue() + err.getvalue()
    check("nothing secret printed", any(s in text for s in [*TOKENS.values(), "secret detail", "secret body"]), False)
    check("exit 0", code, 0)
    return out.getvalue()


def printed(data):
    return json.loads(invoke(data))


def git(*args):
    env = dict(os.environ, GIT_CONFIG_GLOBAL="/dev/null", GIT_CONFIG_NOSYSTEM="1", GIT_AUTHOR_NAME="t",
               GIT_AUTHOR_EMAIL="t@example.invalid", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.invalid")
    subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, env=env)


def commit(*paths):
    for path in paths:
        target = repo / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text((target.read_text() if target.exists() else "") + "x")
    git("add", "-A")
    git("commit", "--allow-empty", "--no-verify", "-m", "change")


def changelog(text):
    """Commits `text` as the changelog on origin/main; None removes the file."""
    target = repo / rs.CHANGELOG
    if text is None:
        target.unlink()
    else:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
    git("add", "-A")
    git("commit", "--allow-empty", "--no-verify", "-m", "changelog")
    git("update-ref", "refs/remotes/origin/main", "HEAD")


def entries(*versions):
    return json.dumps([{"versionName": v} for v in versions])


def row(code, name, status, fraction, review):
    return {"track": "production", "name": name, "version_name": rs.code_to_version(code), "version_code": str(code),
            "status": status, "user_fraction": fraction, "review_state": review}


def summary(name, status, fraction, review):
    return {"version_name": name, "status": status, "user_fraction": fraction, "review_state": review}


def android_of(*edits, reviews):
    data = recorded(tracks={"tracks": [{"track": "production", "releases": list(edits)}]},
                    releases=reviews if isinstance(reviews, int) else {"releases": reviews})
    return printed(data)


with tempfile.TemporaryDirectory() as tmp:
    repo = Path(tmp) / "repo"
    repo.mkdir()
    state_file = Path(tmp) / "rollout-steps.json"
    os.environ["SHUTTLE2_ROLLOUT_STATE"] = str(state_file)  # read when play_gate is first imported
    gate, vitals = rs.gate_modules()
    healthy = {"crash": {"26112001": 0.002}, "anr": {"26112001": 0.001}}
    rates, vitals_reads = [healthy], []

    def fake_rates():
        vitals_reads.append(1)
        if isinstance(rates[0], Exception):
            raise rates[0]
        return rates[0]

    vitals.rates_by_code = fake_rates
    git("init", "-q")
    commit("android/a", "ios/a")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    rs.ROOT = repo
    changelog(entries("2026.11.19", "1.0.10"))
    nothing = {"tag": None, "commits": None, "changelog_fragments": None}

    got = printed(recorded())
    check("no tag at all", (got["unreleased"], got["errors"]),
          ({"android": {**nothing, "prepared": "2026.11.19"}, "ios": {**nothing, "prepared": None}},
           [{"section": "unreleased.android", "message": "no release tag"},
            {"section": "unreleased.ios", "message": "no release tag"}]))

    # Only the other platform is tagged: neither may borrow it.
    git("tag", "ios/v26120101")
    git("tag", "android/v26120101")
    got = printed(recorded())["unreleased"]
    check("an ios tag is never Android's", (got["android"]["tag"], got["ios"]["tag"]), (None, "ios/v26120101"))
    git("tag", "-d", "ios/v26120101")
    git("tag", "v26120201")
    got = printed(recorded())["unreleased"]
    check("an Android tag is never iOS's", (got["android"]["tag"], got["ios"]["tag"]), ("v26120201", None))
    git("tag", "-d", "v26120201", "android/v26120101")

    git("tag", "v26111501")
    git("tag", "ios/v26100601")
    commit("android/b")
    git("tag", "v26111901")
    git("tag", "v1.0.10")
    commit("android/c", "android/changelog.d/1-one.json", "android/changelog.d/SINCE")
    commit("shared/d")
    commit("ios/e")
    commit("website/f")
    commit("ios/g")
    commit("ios/h")
    git("update-ref", "refs/remotes/origin/main", "HEAD")
    commit("android/not-on-main", "android/changelog.d/2-two.json", "shared/not-on-main")

    full = printed(recorded())
    check("unreleased counts the shipping paths on origin/main", full["unreleased"],
          {"android": {"tag": "v26111901", "commits": 2, "changelog_fragments": 1, "prepared": None},
           "ios": {"tag": "ios/v26100601", "commits": 4, "changelog_fragments": 4, "prepared": None}})
    check("top level keys", list(full), ["generated_at", "android", "ios", "unreleased", "errors"])
    check("generated_at and no errors", (full["generated_at"], full["errors"]), ("2026-11-28T01:00:00Z", []))
    check("full rollout", full["android"], {
        "production": summary("2026.11.19", "completed", None, "PUBLISHED"),
        "tracks": [row(26111901, "2026.11.19", "completed", None, "PUBLISHED")],
        "review_state_unavailable": None, "actions": []})
    check("ios on sale", full["ios"], {
        "on_sale_version": "1.0", "live_version": "1.0", "phased": None, "review_state": None, "review": [],
        "testflight": [{"version": "2026.10.06", "build": "26100601", "state": "VALID", "beta_review_state": None,
                        "external_state": "IN_BETA_TESTING"}]})

    printed(recorded())
    check("only reads, plus an edit opened and deleted",
          sorted((m, p.rsplit("/", 2)[-2], p.rsplit("/", 1)[-1]) for m, _, p, _ in requests if m != "GET"),
          [("DELETE", "edits", "e1"), ("POST", "com.simplecityapps.shuttle", "edits")])
    check("every request is bounded", {t for *_, t in requests}, {30})

    got = android_of(edit_release(26112001, "inProgress", 0.2, "2026.11.20"),
                     edit_release(26111901, "completed", name="2026.11.19"),
                     reviews=[listed(26112001, "PUBLISHED", "2026.11.20"),
                              listed(26111901, "PUBLISHED", "2026.11.19")])["android"]
    check("staged rollout", (got["production"], got["tracks"]), (
        summary("2026.11.20", "inProgress", 0.2, "PUBLISHED"),
        [row(26112001, "2026.11.20", "inProgress", 0.2, "PUBLISHED"),
         row(26111901, "2026.11.19", "completed", None, "PUBLISHED")]))

    # The published one may have been at 20%: the edit no longer says.
    got = android_of(edit_release(26112001, "completed", name="2026.11.20"),
                     reviews=[listed(26112001, "IN_REVIEW", "2026.11.20"),
                              listed(26111901, "PUBLISHED", "2026.11.19")])["android"]
    check("a release in review is not live", (got["production"], got["tracks"]), (
        summary("2026.11.20", "completed", None, "IN_REVIEW"),
        [row(26112001, "2026.11.20", "completed", None, "IN_REVIEW"),
         row(26111901, "2026.11.19", None, None, "PUBLISHED")]))

    for name, code, version_name, fraction, state in [("a held raise", 26112001, "2026.11.20", 0.5, "IN_REVIEW"),
                                                      ("a rejected raise", 26112001, "2026.11.20", 0.5, "NOT_APPROVED"),
                                                      ("a held new code", 26112101, "2026.11.21", 0.05, "IN_REVIEW")]:
        got = android_of(edit_release(code, "inProgress", fraction, version_name),
                         edit_release(26111901, "completed", name="2026.11.19"),
                         reviews=[listed(code, state, version_name),
                                  listed(26111901, "PUBLISHED", "2026.11.19")])["android"]
        check(f"production of {name}", got["production"], summary(version_name, "inProgress", fraction, state))

    states = [listed(26112001, s, "2026.11.20") for s in ("IN_REVIEW", "NOT_APPROVED")]
    for reviews in (states, states[::-1]):
        got = android_of(edit_release(26112001, "inProgress", 0.5), reviews=reviews)["android"]
        check("rejected wins", got["tracks"][0]["review_state"], "NOT_APPROVED")

    for state in ("IN_REVIEW", "APPROVED_NOT_PUBLISHED", "NOT_APPROVED", "NOT_SENT_FOR_REVIEW", "SOMETHING_NEW"):
        pair = [listed(26112001, state, "2026.11.20"), listed(26112001, "PUBLISHED", "2026.11.20")]
        for reviews in (pair, pair[::-1]):
            for status, fraction in (("inProgress", 0.2), ("halted", 0.2), ("completed", None)):
                got = android_of(edit_release(26112001, status, fraction, "2026.11.20"), reviews=reviews)["android"]
                check(f"{state} change to {status}: production", got["production"],
                      summary("2026.11.20", status, fraction, state))
                check(f"{state} change to {status}", got["tracks"],
                      [row(26112001, "2026.11.20", status, fraction, state),
                       row(26112001, "2026.11.20", None, None, "PUBLISHED")])

    got = android_of(edit_release(26111901, "completed"), reviews=429)
    check("no review states", (got["android"], got["errors"]), (
        {"production": summary("2026.11.19", None, None, None),
         "tracks": [row(26111901, None, None, None, None)],
         "review_state_unavailable": "Play releases: HTTP 429", "actions": []}, []))
    check("no review states, as text", invoke(recorded(releases=429), argv=()).splitlines()[1:3],
          ["android  production 2026.11.19", "         review state unavailable: Play releases: HTTP 429"])

    got = printed(recorded(appStoreVersions={"data": [version("v2", "1.1", "IN_REVIEW"),
                                                      version("v1", "1.0", "READY_FOR_SALE")]}))["ios"]
    check("ios in review", (got["live_version"], got["review_state"], got["review"]),
          ("1.0", "IN_REVIEW", [{"version": "1.1", "state": "IN_REVIEW"}]))
    got = printed(recorded(appStoreVersionPhasedRelease={"data": {"attributes": {
        "phasedReleaseState": "ACTIVE", "currentDayNumber": 3}}}))["ios"]
    check("ios phased", got["phased"], {"state": "ACTIVE", "day": 3, "total_days": 7})
    got = printed(recorded(lookup={"resultCount": 0}))["ios"]
    check("approved, not on sale", (got["live_version"], got["on_sale_version"]), ("1.0", None))
    got = printed(recorded(appStoreVersions={"data": []}, builds={"data": []}))["ios"]
    check("nothing on the App Store", (got["live_version"], got["testflight"]), (None, []))

    for name, parts, section, message in [
        ("Play refused", {"edit": 403}, "android", "Play open edit: HTTP 403"),
        ("Play tracks failing", {"tracks": 500}, "android", "Play tracks: HTTP 500"),
        ("Play wrong shape", {"tracks": {}}, "android", "Play tracks: no production track"),
        ("ASC refused", {"apps": 401}, "ios", "App Store Connect apps: HTTP 401"),
        ("ASC unreachable", {"builds": urllib.error.URLError("https://secret detail")}, "ios",
         "App Store Connect builds: URLError"),
        ("ASC wrong shape", {"appStoreVersions": {"detail": "secret detail"}}, "ios", "KeyError"),
    ]:
        got = printed(recorded(**parts))
        other = "ios" if section == "android" else "android"
        check(f"{name} nulls its section only", (got[section], got[other], got["errors"]),
              (None, full[other], [{"section": section, "message": message}]))

    printed(recorded(tracks=500))
    check("a failed read still deletes the edit", [m for m, *_ in requests if m == "DELETE"], ["DELETE"])

    def no_key():
        raise rs.Unanswered("secret GOOGLE_SERVICE_ACCOUNT unavailable")

    rs.play_token = no_key
    got = printed(recorded(apps=500))
    check("both stores failing is still a report",
          (got["android"], got["ios"], [e["section"] for e in got["errors"]], got["unreleased"]),
          (None, None, ["android", "ios"], full["unreleased"]))
    rs.play_token = lambda: TOKENS["androidpublisher.googleapis.com"]

    check("text", invoke(recorded(), argv=()).splitlines(), [
        "Release status 2026-11-28T01:00:00Z", "android  production 2026.11.19 completed", "ios      live 1.0",
        "         testflight 2026.10.06 (26100601) VALID", "android  2 commits since v26111901",
        "ios      4 commits since ios/v26100601"])

    # The real App Store token path, with the Keychain and openssl faked so that one of them hangs.
    for key in ("ASC_KEY_ID", "ASC_ISSUER_ID", "ASC_KEY_PATH"):
        os.environ.pop(key, None)
    real_run = subprocess.run
    rs.asc_token, rs.ROOT = real_asc_token, Path(sys.argv[1]).parent.parent
    unreleased_section, rs.unreleased_section = rs.unreleased_section, lambda: (full["unreleased"], [])
    for hanging in ("secret", "openssl"):
        bounds = []

        def fake_run(cmd, *args, **kwargs):
            assert cmd[0] in ("secret", "openssl"), cmd[0]
            bounds.append((cmd[0], kwargs.get("timeout")))
            if cmd[0] == hanging:
                raise subprocess.TimeoutExpired(["secret detail"], kwargs.get("timeout"))
            return subprocess.CompletedProcess(cmd, 0, stdout="stored", stderr="")

        subprocess.run = fake_run
        try:
            got = printed(recorded())
        finally:
            subprocess.run = real_run
        check(f"a hanging {hanging} is an ios error", (got["ios"], got["android"], got["errors"]),
              (None, full["android"], [{"section": "ios", "message": "TimeoutExpired"}]))
        check(f"every call up to the hanging {hanging} is bounded", ({t for _, t in bounds}, bounds[-1][0]),
              ({10}, hanging))
    rs.asc_token, rs.ROOT = lambda: TOKENS["api.appstoreconnect.apple.com"], repo
    rs.unreleased_section = unreleased_section

    got = printed(recorded(edit=401))
    check("Play 401", (got["android"], got["ios"], got["errors"]),
          (None, full["ios"], [{"section": "android", "message": "Play open edit: HTTP 401"}]))

    got = printed(recorded(delete=500))
    check("a failed edit delete costs nothing", (got, [m for m, *_ in requests if m == "DELETE"]), (full, ["DELETE"]))

    got = android_of(edit_release(26112001, "halted", 0.1, "2026.11.20"),
                     edit_release(26111901, "completed", name="2026.11.19"),
                     reviews=[listed(26112001, "PUBLISHED", "2026.11.20"),
                              listed(26111901, "PUBLISHED", "2026.11.19")])["android"]
    check("halted rollout", (got["production"], got["tracks"]), (
        summary("2026.11.20", "halted", 0.1, "PUBLISHED"),
        [row(26112001, "2026.11.20", "halted", 0.1, "PUBLISHED"),
         row(26111901, "2026.11.19", "completed", None, "PUBLISHED")]))

    def staged(fraction=0.2, states=("PUBLISHED",), status="inProgress", after=0, argv=("--json",)):
        """A run `after` hours past NOW with 26112001 at `fraction`; `states` None is a failed releases.list."""
        production = [edit_release(26112001, status, fraction, "2026.11.20"),
                      edit_release(26111901, "completed", name="2026.11.19")]
        reviews = 429 if states is None else {"releases": [
            *(listed(26112001, s, "2026.11.20") for s in states), listed(26111901, "PUBLISHED", "2026.11.19")]}
        data = recorded(tracks={"tracks": [{"track": "production", "releases": production}]}, releases=reviews)
        vitals_reads.clear()
        out = invoke(data, argv, NOW + timedelta(hours=after))
        return json.loads(out) if argv else out.splitlines()

    def acted(got):
        return got["android"]["actions"], got["errors"]

    def fresh():
        state_file.unlink(missing_ok=True)
        rates[0] = healthy

    at20 = "Android 2026.11.20 production at 20%"

    fresh()
    got = staged()
    check("first sight: waiting, vitals unread", (acted(got), len(vitals_reads)), (([], []), 0))
    check("one releases.list call a run", sum(p.endswith("/releases") for _, _, p, _ in requests), 1)
    check("first sight is recorded", json.loads(state_file.read_text())["26112001"],
          {"fraction": 0.2, "live_at": NOW.isoformat()})
    check("still waiting", (acted(staged(after=47)), len(vitals_reads)), (([], []), 0))
    check("due at 20%", acted(staged(after=49)), ([at20, "  next 50%: play rollout 0.5"], []))
    check("due, as text", [line.strip() for line in staged(after=49, argv=()) if "rollout" in line or at20 in line],
          [at20, "next 50%: play rollout 0.5"])

    check("raise in review", (acted(staged(0.5, ("PUBLISHED", "IN_REVIEW"), after=99)), len(vitals_reads)),
          (([], []), 0))

    staged(0.5, after=100)
    rates[0] = healthy
    check("due for 100%", acted(staged(0.5, after=149)),
          (["Android 2026.11.20 production at 50%", "  next 100%: play rollout complete"], []))

    rates[0] = {"crash": {"26112001": 0.02}, "anr": {"26112001": 0.001}}
    check("unhealthy", acted(staged(0.5, after=149)),
          (["Android 2026.11.20 production at 50%: play crash 2.00% is not under 1.09%"], []))
    rates[0] = {"crash": {}, "anr": {}}
    check("no vitals yet", acted(staged(0.5, after=149)),
          (["Android 2026.11.20 production at 50%: play vitals: no data for the staged code yet"], []))
    rates[0] = RuntimeError("secret detail")
    check("vitals unreadable", acted(staged(0.5, after=149)),
          (["Android 2026.11.20 production at 50%: play vitals unreadable"],
           [{"section": "android.actions", "message": "RuntimeError"}]))

    rates[0] = healthy
    check("review unread", (acted(staged(0.5, None, after=149)), len(vitals_reads)),
          (([f"Android 2026.11.20 production at 50%: review state unreadable: cannot tell whether this percentage is "
             "live"], []), 0))

    check("halted", acted(staged(0.5, status="halted", after=150)), ([], []))
    check("a halt restarts the wait", "live_at" in json.loads(state_file.read_text())["26112001"], False)
    check("resumed: waiting again", acted(staged(0.5, after=151)), ([], []))

    fresh()
    state_file.mkdir()
    got = staged()
    check("gate failure", (got["android"]["actions"], got["android"]["production"], got["errors"]),
          ([], summary("2026.11.20", "inProgress", 0.2, "PUBLISHED"),
           [{"section": "android.actions", "message": "IsADirectoryError"}]))
    state_file.rmdir()

    before = subprocess.run(["git", "-C", str(repo), "rev-parse", "refs/remotes/origin/main"],
                                       check=True, capture_output=True, text=True).stdout.strip()
    git("checkout", "-q", "--detach", before)

    def prepared():
        got = printed(recorded())
        return got["unreleased"]["android"]["prepared"], got["unreleased"]["ios"]["prepared"], got["errors"]

    for name, versions, want in [("newer than the tag", ("2026.11.20", "2026.11.19"), "2026.11.20"),
                                 ("equal to the tag", ("2026.11.19",), None),
                                 ("older than the tag", ("2026.11.18",), None),
                                 ("a pre-date version", ("1.0.10",), None)]:
        changelog(entries(*versions))
        check(f"changelog {name}", prepared(), (want, None, []))

    # Only origin/main's copy counts, not the working tree's.
    (repo / rs.CHANGELOG).write_text(entries("2026.12.01"))
    check("an uncommitted changelog is ignored", prepared(), (None, None, []))

    for name, text, message in [("not JSON", "[", "JSONDecodeError"),
                                ("empty", "[]", "changelog: unexpected shape"),
                                ("not a list", "{}", "changelog: unexpected shape"),
                                ("without a version", "[{}]", "changelog: unexpected shape"),
                                ("with a numeric version", entries(1), "changelog: unexpected shape"),
                                ("missing", None, "git show failed")]:
        changelog(text)
        got = printed(recorded())
        check(f"changelog {name}", (got["unreleased"]["android"]["prepared"], got["errors"]),
              (None, [{"section": "unreleased.android", "message": message}]))
        check(f"changelog {name} keeps the counts", got["unreleased"]["android"]["tag"], "v26111901")
    git("update-ref", "refs/remotes/origin/main", before)

    # A hotfix tagged on its own branch is newer than anything on main.
    git("checkout", "-q", "-b", "hotfix", "v26111501")
    commit("android/hotfix")
    git("tag", "v26112001")
    got = printed(recorded())
    check("newest tag off main: counted from the newest on main", (got["unreleased"], got["errors"]),
          ({"android": {"tag": "v26111901", "commits": 2, "changelog_fragments": 1, "prepared": None,
                        "off_main_tag": "v26112001"},"ios": full["unreleased"]["ios"]}, []))

    git("tag", "-d", "v26111501", "v26111901")
    got = printed(recorded())
    check("only an off-main tag", (got["unreleased"]["android"], got["errors"]),
          ({**nothing, "prepared": None, "off_main_tag": "v26112001"},
           [{"section": "unreleased.android", "message": "no release tag on origin/main"}]))

for line in bad:
    print("FAIL", line)
print("release-status test:", "FAIL" if bad else f"ok ({checks} checks)")
sys.exit(1 if bad else 0)
PY
