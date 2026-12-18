#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Changes the staged release on the Play production track and leaves every other release as it is.

  play_rollout.py --package P --action fraction|complete|halt [--fraction F] [--dry-run]

Credentials: the service-account JSON file named by PLAY_CREDENTIALS_FILE (the `play` script writes it
0600 into its temp dir and deletes it on exit). Opens an edit, replaces the track, commits; --dry-run
and every error path delete the edit unsent. After the commit it reads the track back and exits 3 when Play
does not report the intended state (Managed Publishing may be holding the change). Exit 5: committed with
changesNotSentForReview because Play refused to send it for review; the owner sends it in Play Console.
"""
import argparse
import copy
import http.client
import json
import os
import sys
import urllib.error
import urllib.request

API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
TRACK = "production"


class Refusal(Exception):
    pass


def transform(releases, action, fraction=None):
    """Returns the new release list for the track; raises Refusal when the action does not apply."""
    wanted = ("inProgress",) if action == "halt" else ("inProgress", "halted")
    staged = [r for r in releases if r.get("status") in wanted]
    if not staged:
        raise Refusal(f"no staged release ({' or '.join(wanted)}) on {TRACK}; nothing to {action}")
    if len(staged) > 1:
        raise Refusal(f"{len(staged)} staged releases on {TRACK}; change it in Play Console")
    old = staged[0]
    new = copy.deepcopy(old)
    if action == "fraction":
        current = old.get("userFraction", 0)
        if old["status"] == "inProgress" and fraction <= current:
            raise Refusal(f"fraction {fraction:g} is not above the current {current:g}")
        new["status"] = "inProgress"
        new["userFraction"] = fraction
    elif action == "halt":
        new["status"] = "halted"
    elif action == "complete":
        new["status"] = "completed"
        new.pop("userFraction", None)
    else:
        raise Refusal(f"unknown action {action}")
    if action == "complete":
        # Play keeps one completed release per track.
        return [new] + [r for r in releases if r is not old and r.get("status") != "completed"]
    return [new if r is old else r for r in releases]


def describe(r):
    frac = f" fraction={r['userFraction']:g}" if "userFraction" in r else ""
    return f"{','.join(r.get('versionCodes', []))} {r.get('status')}{frac}"


def show(label, releases):
    print(f"{label}:")
    for r in releases:
        print(f"  {describe(r)}")


def same_state(intended, reported):
    """True when Play reports the same releases, statuses and fractions, ignoring order."""
    def key(r):
        frac = round(r["userFraction"], 6) if "userFraction" in r else -1
        return (tuple(sorted(r.get("versionCodes", []))), r.get("status"), frac)
    return sorted(map(key, intended)) == sorted(map(key, reported))


class PlayError(SystemExit):
    """A failed Play call that exits with its message; status is the HTTP code, None for a network failure."""

    def __init__(self, message, status=None):
        super().__init__(message)
        self.status = status


def call(token, method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    headers = {"Authorization": f"Bearer {token}"}
    if data:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, method=method, headers=headers, data=data)
    what = f"Play API {method} {url.split('/applications/')[-1]}"
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raise PlayError(f"error: {what}: HTTP {e.code} {e.read().decode()[:500]}", e.code)
    except (urllib.error.URLError, OSError, ValueError, http.client.HTTPException) as e:
        raise PlayError(f"error: {what}: {type(e).__name__}: {e}")


# Committed but waiting for the owner to send it for review: neither success nor failure to callers.
NOT_SENT_EXIT = 5
NOT_SENT_MESSAGE = ("committed, not sent for review: send it from Play Console > Publishing overview")


def commit_edit(token, base, edit):
    """Commits the edit. True when it also went to review; False when Play only accepted it unsent (the
    caller exits NOT_SENT_EXIT). Any other failure, including the retry's, raises PlayError."""
    url = f"{base}/edits/{edit}:commit"
    try:
        call(token, "POST", url)
        return True
    except PlayError as e:
        # Managed Publishing can reject the automatic review submission; only that 400 names the parameter.
        if e.status != 400 or "changesNotSentForReview" not in str(e.code):
            raise
    call(token, "POST", f"{url}?changesNotSentForReview=true")
    print(f"\n!!! {NOT_SENT_MESSAGE} !!!\n", flush=True)
    return False


def read_back(token, base):
    """Returns the production track as Play holds it now, read from a fresh edit that is deleted unsent."""
    edit = call(token, "POST", f"{base}/edits")["id"]
    try:
        return call(token, "GET", f"{base}/edits/{edit}/tracks/{TRACK}").get("releases", [])
    finally:
        try:
            call(token, "DELETE", f"{base}/edits/{edit}")
        except BaseException:
            pass


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--package", required=True)
    p.add_argument("--action", required=True, choices=["fraction", "complete", "halt"])
    p.add_argument("--fraction", type=float)
    p.add_argument("--dry-run", action="store_true")
    a = p.parse_args()
    if a.action == "fraction" and (a.fraction is None or not 0 < a.fraction < 1):
        p.error("--fraction must be above 0 and below 1 for --action fraction")

    from google.auth.transport.requests import Request
    from google.oauth2 import service_account

    path = os.environ.get("PLAY_CREDENTIALS_FILE")
    if not path:
        sys.exit("error: PLAY_CREDENTIALS_FILE is not set")
    creds = service_account.Credentials.from_service_account_file(
        path, scopes=["https://www.googleapis.com/auth/androidpublisher"])
    try:
        creds.refresh(Request())
    except Exception as e:
        sys.exit(f"error: cannot authenticate with secret shuttle2/GOOGLE_SERVICE_ACCOUNT: {e}")
    token = creds.token

    base = f"{API}/{a.package}"
    edit = call(token, "POST", f"{base}/edits")["id"]
    committed = False
    try:
        track = call(token, "GET", f"{base}/edits/{edit}/tracks/{TRACK}")
        before = track.get("releases", [])
        try:
            after = transform(before, a.action, a.fraction)
        except Refusal as e:
            sys.exit(f"error: {e}")
        staged = [r for r in before if r.get("status") in ("inProgress", "halted")]
        print(f"staged-version-code: {max(int(v) for v in staged[0]['versionCodes'])}")
        show("before", before)
        show("after", after)
        if a.dry_run:
            print("dry run: edit deleted unsent")
            return
        call(token, "PUT", f"{base}/edits/{edit}/tracks/{TRACK}", {"track": TRACK, "releases": after})
        sent = commit_edit(token, base, edit)
        committed = True
        if not sent:
            sys.exit(NOT_SENT_EXIT)
        print("committed")
        live = read_back(token, base)
        show("Play now reports", live)
        if not same_state(after, live):
            print("Not live yet: check Play Console > Publishing overview (Managed Publishing may be holding it) "
                  "and publish or halt there.")
            sys.exit(3)
    finally:
        if not committed:
            try:
                call(token, "DELETE", f"{base}/edits/{edit}")
            except BaseException:
                pass


if __name__ == "__main__":
    main()
