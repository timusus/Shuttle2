#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Read-only: per Play track, the live release and any pending one with its review state.

  play_status.py --package P [--track T] [--json]

The edits API reports an in-review release as completed; only tracks.releases.list carries
IN_REVIEW / APPROVED_NOT_PUBLISHED / NOT_APPROVED / NOT_SENT_FOR_REVIEW. Play gives no submission time, so
review age counts from the git tag v<versionCode>. Credentials: PLAY_CREDENTIALS_FILE.

A change to the live code (fraction, completed, halted) gets its own unpublished row carrying the edit's status
and fraction; the PUBLISHED row then has neither, as what users have is unknown.
"""
import argparse
import json
import subprocess
import sys
from datetime import datetime, timezone

from play_notes import TRACKS, authenticate, version_name
from play_rollout import API, call

REVIEW_STUCK_HOURS = 48


def state_of(r):
    return r.get("releaseLifecycleState", "?").removeprefix("RELEASE_LIFECYCLE_STATE_")


def code_of(r):
    return max((str(a["versionCode"]) for a in r.get("activeArtifacts", []) if "versionCode" in a), key=int,
               default=None)


def age_text(secs):
    return f"{int(secs // 3600)}h" if secs < 48 * 3600 else f"{int(secs // 86400)}d"


def review_text(state, since, now):
    """(plain-words state, attention message or None)."""
    secs = (now - since).total_seconds() if since else None
    if state == "IN_REVIEW":
        text = f"in review {age_text(secs)} since tag" if secs is not None else "in review"
        return text, ("in review over 48h" if secs is not None and secs > REVIEW_STUCK_HOURS * 3600 else None)
    if state == "APPROVED_NOT_PUBLISHED":
        return "approved, not published", "approved: publish it in Play Console"
    if state == "NOT_APPROVED":
        return "rejected", "rejected by Play review"
    if state == "NOT_SENT_FOR_REVIEW":
        return "not sent for review", "not sent for review: send it from Play Console > Publishing overview"
    return state.lower().replace("_", " "), None


def track_rows(track, releases, edit_releases, tag_times, now):
    """(rows, attention) for one tracks.releases.list answer; edit_releases maps versionCode to the edits release."""
    published = [r for r in releases if state_of(r) == "PUBLISHED"]
    live = max(published, key=lambda r: int(code_of(r) or 0), default=None)
    live_code = int(code_of(live) or 0) if live else 0
    pending = [r for r in releases if state_of(r) != "PUBLISHED" and int(code_of(r) or 0) >= live_code]
    changing = any(int(code_of(r) or 0) == live_code for r in pending)
    rows, attention = [], []
    for r in ([live] if live else []) + sorted(pending, key=lambda r: int(code_of(r) or 0)):
        code = code_of(r)
        edit = edit_releases.get(code, {})
        state = state_of(r)
        # A change to the live code was sent long after its tag, so the tag cannot age it.
        tagged = None if live and r is not live and int(code or 0) == live_code else tag_times.get(code)
        since = tagged if state == "IN_REVIEW" else None
        text, warn = review_text(state, tagged, now)
        name = r.get("releaseName") or edit.get("name") or version_name(code) or "?"
        # The edit holds the change, not what users have, while the live code has one unpublished.
        shown = {} if r is live and changing else edit
        rows.append({"track": track, "version_code": code, "name": name, "status": shown.get("status"),
                     "user_fraction": shown.get("userFraction"), "review_state": state, "review": text,
                     "in_review_since": since.isoformat() if since else None, "live": r is live})
        if warn and r is not live:
            attention.append(f"{track} {name} ({code}) {warn}")
    return rows, attention


def row_line(row):
    frac = f" {row['user_fraction'] * 100:g}%" if row["user_fraction"] is not None else ""
    status = f" {row['status']}" if row["status"] else ""
    return f"  {row['track']:<10} {row['name']} ({row['version_code']}){status}{frac}: {row['review']}"


def tag_time(code):
    out = subprocess.run(["git", "for-each-ref", "--format=%(creatordate:iso-strict)", f"refs/tags/v{code}"],
                         capture_output=True, text=True).stdout.strip()
    return datetime.fromisoformat(out) if out else None


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--package", required=True)
    p.add_argument("--track", choices=TRACKS)
    p.add_argument("--json", action="store_true")
    a = p.parse_args()
    token = authenticate()
    base = f"{API}/{a.package}"
    now = datetime.now(timezone.utc)
    edit = call(token, "POST", f"{base}/edits")["id"]
    rows, attention = [], []
    try:
        for t in ([a.track] if a.track else TRACKS):
            releases = call(token, "GET", f"{base}/tracks/{t}/releases").get("releases", [])
            edits = {c: r for r in call(token, "GET", f"{base}/edits/{edit}/tracks/{t}").get("releases", [])
                     for c in r.get("versionCodes", [])}
            codes = {code_of(r) for r in releases} - {None}
            r, w = track_rows(t, releases, edits, {c: tag_time(c) for c in codes}, now)
            rows += r
            attention += w
    finally:
        try:
            call(token, "DELETE", f"{base}/edits/{edit}")
        except BaseException:
            pass
    if a.json:
        print(json.dumps({"releases": rows, "attention": attention}, indent=2))
        return
    for line in attention:
        print(f"ACTION: {line}")
    for row in rows:
        print(row_line(row))
    if not rows:
        print("no releases")


if __name__ == "__main__":
    main()
