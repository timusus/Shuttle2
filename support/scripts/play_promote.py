#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Puts one internal build on the given tracks inside a single Play edit, so Play sees one submission.

  play_promote.py --package P --tracks alpha[,beta,production] [--version-code N] [--fraction F]
                  [--previous complete|supersede] [--dry-run | --verify-only]

One edit: tracks.get internal, tracks.update for each target, one commit. Without --version-code the highest
completed release on internal is used; a version code that internal does not hold is refused (no release notes).
Internal's releaseNotes are carried to every target; when internal has none, the text derived from changelog.json
(play_notes.py) is attached.
Production gets inProgress at --fraction (default 0.05; 1 means completed), every other track completed. An
older inProgress or halted production release is never dropped silently: --previous is required (also by
--dry-run and --verify-only, which refuse without it). supersede drops it and keeps the completed release;
complete makes the inProgress one the track's completed release in the same edit, beside the new staged build
(a halted one is refused). A production build newer than every live build on alpha or beta, when those tracks
are not promoted too, would replace it for their testers (a 1.0.x hotfix over the rewrite): refused unless
--over-testers. A track that already holds the version code (not halted) is left alone, so a rerun
never commits twice; a halted release of the code is refused. Credentials: PLAY_CREDENTIALS_FILE (the `play`
script writes it). --dry-run reads the tracks through an edit that is deleted unsent; with no credentials and
--version-code it prints the offline plan. --verify-only plans and never commits. After the commit the tracks
are read back; exit 3 when Play does not report the intended state (Managed Publishing may be holding it),
exit 4 when the commit call failed with an unknown outcome (5xx, timeout, network); a definite 4xx rejection
exits 1 with nothing committed. Exit 5: committed with changesNotSentForReview because Play refused to send it
for review; the owner sends it.
"""
import argparse
import copy
import os
import sys

import play_notes
from play_rollout import API, NOT_SENT_EXIT, PlayError, Refusal, call, commit_edit, same_state, show

SUPPORTED = ("production", "beta", "alpha")
TESTING = ("beta", "alpha")


def source_release(internal, version_code):
    """Returns the internal release to promote: the given code, else the highest completed one."""
    if version_code is not None:
        for r in internal:
            if str(version_code) in r.get("versionCodes", []):
                return r
        raise Refusal(f"version code {version_code} is not on internal; refusing to promote without its release notes")
    done = [r for r in internal if r.get("status") == "completed" and r.get("versionCodes")]
    if not done:
        raise Refusal("no completed release on internal to promote")
    return max(done, key=lambda r: max(int(v) for v in r["versionCodes"]))


def attach_notes(src, notes):
    """src with the changelog-derived notes when internal carries none; every promoted release copies src's notes."""
    if src.get("releaseNotes") or not notes:
        return src
    return {**src, "releaseNotes": play_notes.release_notes(notes)}


def target_release(src, track, fraction):
    new = {"versionCodes": list(src["versionCodes"])}
    if "releaseNotes" in src:
        new["releaseNotes"] = copy.deepcopy(src["releaseNotes"])
    if "name" in src:
        new["name"] = src["name"]
    if track == "production" and fraction < 1:
        new["status"] = "inProgress"
        new["userFraction"] = fraction
    else:
        new["status"] = "completed"
    return new


def pct(r):
    return f" {r['userFraction'] * 100:g}%" if "userFraction" in r else ""


def staged_choice(current, track, previous):
    """Returns the staged production release to complete, or None; raises Refusal while the choice is open."""
    staged = [r for r in current if r.get("status") in ("inProgress", "halted")]
    if track != "production" or not staged or previous == "supersede":
        return None
    desc = ", ".join(f"{'/'.join(r.get('versionCodes', []))} {r['status']}{pct(r)}" for r in staged)
    if previous is None:
        raise Refusal(f"{track}: {desc} would be superseded; pass --previous complete|supersede "
                      "(complete finishes it to 100% in the same edit, supersede drops it)")
    if len(staged) > 1 or staged[0]["status"] == "halted":
        raise Refusal(f"{track}: {desc} cannot be completed by the promote; resolve it in Play Console")
    return staged[0]


def plan_track(current, track, src, fraction, previous=None):
    """Returns the new release list for the track; raises Refusal when it cannot hold the promoted build."""
    new = target_release(src, track, fraction)
    codes = set(new["versionCodes"])
    held = [r for r in current if codes & set(r.get("versionCodes", []))]
    halted = [r for r in held if r.get("status") == "halted"]
    if halted:
        raise Refusal(f"{track} holds {sorted(codes)} in halted status; resolve it in Play Console, do not tag")
    if held:
        return copy.deepcopy(current)
    others = [r for r in current if r.get("status") not in ("inProgress", "halted")]
    unknown = [r for r in others if r.get("status") != "completed"]
    if unknown:
        raise Refusal(f"{track} holds a {unknown[0].get('status')} release ({unknown[0].get('versionCodes')}) "
                      "that the API cannot carry alongside a new one; resolve it in Play Console")
    old = staged_choice(current, track, previous)
    if new["status"] == "completed":
        # Play keeps one completed release per track, so a full rollout already covers the old staged one.
        return [new]
    if old is not None:
        # The old release reaches everyone and replaces the older completed one; the new build stages beside it.
        done = {k: v for k, v in old.items() if k != "userFraction"}
        done["status"] = "completed"
        return [new, done]
    if len(others) > 1:
        raise Refusal(f"{track} holds {len(others)} completed releases; resolve it in Play Console")
    return [new] + others


def superseded(current, intended):
    """Version codes of the staged (inProgress or halted) releases that the intended list drops."""
    kept = {c for r in intended for c in r.get("versionCodes", [])}
    return sorted({c for r in current if r.get("status") in ("inProgress", "halted")
                   for c in r.get("versionCodes", []) if c not in kept})


def shadowed_testers(code, testing):
    """Testing tracks whose newest live build is older than code, as (track, newest); Play serves a tester the
    highest version code they are eligible for, and testers are eligible for production too."""
    shadowed = []
    for track, releases in testing.items():
        live = [int(c) for r in releases if r.get("status") in ("completed", "inProgress")
                for c in r.get("versionCodes", [])]
        if live and max(live) < code:
            shadowed.append((track, max(live)))
    return shadowed


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--package", required=True)
    p.add_argument("--tracks", required=True)
    p.add_argument("--version-code", type=int)
    p.add_argument("--fraction", type=float, default=0.05)
    p.add_argument("--previous", choices=("complete", "supersede"))
    p.add_argument("--dry-run", action="store_true")
    p.add_argument("--verify-only", action="store_true")
    p.add_argument("--over-testers", action="store_true")
    a = p.parse_args()
    tracks = [t for t in a.tracks.split(",") if t]
    if not tracks or any(t not in SUPPORTED for t in tracks) or len(set(tracks)) != len(tracks):
        p.error(f"--tracks needs distinct names from {','.join(SUPPORTED)}")
    if not 0 < a.fraction <= 1:
        p.error("--fraction must be above 0 and at most 1")

    offline = a.dry_run and a.version_code is not None and not os.environ.get("PLAY_CREDENTIALS_FILE")
    if offline:
        src = attach_notes({"versionCodes": [str(a.version_code)], "status": "completed"},
                           play_notes.notes_for_code(a.version_code))
        for t in tracks:
            show(f"planned {t}", [target_release(src, t, a.fraction)])
        print("no credentials: offline plan only, no edit inserted")
        return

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
        try:
            internal = call(token, "GET", f"{base}/edits/{edit}/tracks/internal").get("releases", [])
            src = source_release(internal, a.version_code)
            src = attach_notes(src, play_notes.notes_for_code(max(int(v) for v in src["versionCodes"])))
            intended = {}
            current = {}
            for t in tracks:
                current[t] = call(token, "GET", f"{base}/edits/{edit}/tracks/{t}").get("releases", [])
                intended[t] = plan_track(current[t], t, src, a.fraction, a.previous)
            if "production" in tracks:
                code = max(int(v) for v in src["versionCodes"])
                testing = {t: call(token, "GET", f"{base}/edits/{edit}/tracks/{t}").get("releases", [])
                           for t in TESTING if t not in tracks}
                shadowed = shadowed_testers(code, testing)
                desc = ", ".join(f"{t} (newest {c})" for t, c in shadowed)
                if shadowed and not a.over_testers:
                    raise Refusal(f"production {code} would replace {desc} for those testers; add the tracks to "
                                  "--tracks to ship it there too, or pass --over-testers and upload a newer "
                                  "build to them right after")
                if shadowed:
                    print(f"warning: production {code} replaces {desc} until a newer build reaches them")
        except Refusal as e:
            sys.exit(f"error: {e}")
        todo = [t for t in tracks if not same_state(intended[t], current[t])]
        for t in tracks:
            show(f"{t} before", current[t])
            show(f"{t} after", intended[t])
            for code in superseded(current[t], intended[t]):
                print(f"superseding {t} release {code}")
        if not todo:
            print("already promoted: nothing to change")
            return
        if a.dry_run:
            print("dry run: edit deleted unsent")
            return
        if a.verify_only:
            print(f"error: Play does not report the build on {','.join(todo)} and --verify-only will not commit",
                  file=sys.stderr)
            sys.exit(1)
        for t in todo:
            call(token, "PUT", f"{base}/edits/{edit}/tracks/{t}", {"track": t, "releases": intended[t]})
        try:
            sent = commit_edit(token, base, edit)
        except BaseException as e:
            if isinstance(e, PlayError) and e.status is not None and 400 <= e.status < 500 and e.status != 408:
                # Play rejected the commit, so nothing was committed; the finally block deletes the edit.
                sys.exit(f"{e.code}\nerror: Play rejected the commit; nothing was promoted")
            # A timeout, network error or 5xx may still have committed; a rerun re-plans against Play.
            committed = True
            print(e.code if isinstance(e, SystemExit) else f"error: {type(e).__name__}: {e}", file=sys.stderr)
            print("commit outcome unknown: check Play Console; a rerun re-plans and promotes only what is missing",
                  file=sys.stderr)
            sys.exit(4)
        committed = True
        if not sent:
            sys.exit(NOT_SENT_EXIT)
        print("committed")
        pending = []
        for t in todo:
            probe = call(token, "POST", f"{base}/edits")["id"]
            try:
                live = call(token, "GET", f"{base}/edits/{probe}/tracks/{t}").get("releases", [])
            finally:
                try:
                    call(token, "DELETE", f"{base}/edits/{probe}")
                except BaseException:
                    pass
            show(f"Play now reports {t}", live)
            if not same_state(intended[t], live):
                pending.append(t)
        if pending:
            print(f"Not live yet on {','.join(pending)}: check Play Console > Publishing overview "
                  "(Managed Publishing may be holding it).")
            sys.exit(3)
    finally:
        if not committed:
            try:
                call(token, "DELETE", f"{base}/edits/{edit}")
            except BaseException:
                pass


if __name__ == "__main__":
    main()
