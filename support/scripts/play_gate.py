#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Is the next staged production step due? Read-only.

  play_gate.py check          report; exit 0 due, 1 not due or blocked, 2 cannot tell
  play_gate.py record --code N --fraction F    note when a step went live (the `play rollout` script calls it)

Steps: 5% -> 20% after 24h, 20% -> 50% after 48h, 50% -> 100% after 48h. Play user-perceived crash rate of
the staged version code must be under 1.09% and ANR under 0.47%, and its crash rate no more than 0.3 points
above the previous production version code. Sentry is not readable yet: its half prints "Sentry: unavailable".
A step is never due while Play lists its code with an unpublished change (exit 1), or while its review state
cannot be read (exit 2). Play gives no publish time, so dwell starts at the first `check` or
scripts/release-status run that saw the step PUBLISHED; `record` (a new step was sent) restarts it, as does a run
that sees the release halted. A halt and resume between two runs goes unseen. Credentials as play_vitals.py.
"""
import argparse
import json
import os
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

from play_status import state_of

PACKAGE = "com.simplecityapps.shuttle"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
STATE = Path(os.environ.get("SHUTTLE2_ROLLOUT_STATE", Path.home() / ".config/shuttle2/rollout-steps.json"))
# current fraction -> (next fraction or "complete", minimum dwell at the current one)
STEPS = {0.05: (0.2, timedelta(hours=24)), 0.2: (0.5, timedelta(hours=48)), 0.5: ("complete", timedelta(hours=48))}
MAX_CRASH = 0.0109
MAX_ANR = 0.0047
MAX_CRASH_WORSE = 0.003
UNPUBLISHED = {"NOT_APPROVED": "rejected", "NOT_SENT_FOR_REVIEW": "not sent for review",
               "IN_REVIEW": "in review", "APPROVED_NOT_PUBLISHED": "approved, not published", "DRAFT": "a draft"}


def step_for(fraction):
    for known, step in STEPS.items():
        if abs(known - fraction) < 1e-6:
            return step
    return None


def review_of(listed, codes):
    """PUBLISHED, an UNPUBLISHED state, or None when releases.list does not say."""
    states = {state_of(r) for r in listed
              if codes & {str(a.get("versionCode")) for a in r.get("activeArtifacts", [])}}
    held = next((s for s in UNPUBLISHED if s in states), None)
    return held or ("PUBLISHED" if states == {"PUBLISHED"} else None)


def evaluate(fraction, since, now, new, previous, review="PUBLISHED"):
    """(status, reasons): status is "due", "blocked" or "unknown".

    new and previous are (crash, anr) rates, None while Play has no data; since is when the fraction went live;
    review is what review_of answered."""
    step = step_for(fraction)
    if step is None and review == "PUBLISHED":
        return "unknown", [f"no step defined after {fraction * 100:g}%"]
    nxt, dwell = step or (None, None)
    reasons, unknown = [], []
    if review in UNPUBLISHED:
        reasons.append(f"not published: the change at {fraction * 100:g}% is {UNPUBLISHED[review]}")
    elif review != "PUBLISHED":
        unknown.append("review state unreadable: cannot tell whether this percentage is live")
    elif since is None:
        unknown.append("dwell start unknown")
    elif now - since < dwell:
        left = dwell - (now - since)
        reasons.append(f"dwell: {left.total_seconds() / 3600:.1f}h left of {dwell.total_seconds() / 3600:g}h")
    crash, anr = new
    if crash is None or anr is None:
        unknown.append("play vitals: no data for the staged code yet")
    else:
        if crash >= MAX_CRASH:
            reasons.append(f"play crash {crash * 100:.2f}% is not under {MAX_CRASH * 100:.2f}%")
        if anr >= MAX_ANR:
            reasons.append(f"play ANR {anr * 100:.2f}% is not under {MAX_ANR * 100:.2f}%")
        if previous is not None and previous[0] is not None and crash - previous[0] > MAX_CRASH_WORSE:
            reasons.append(f"play crash {crash * 100:.2f}% is {100 * (crash - previous[0]):.2f} points above the "
                           f"previous version ({previous[0] * 100:.2f}%)")
    if reasons:
        return "blocked", reasons
    if unknown:
        return "unknown", unknown
    return "due", [f"next: {nxt if nxt == 'complete' else f'{nxt * 100:g}%'}"]


def load_state():
    try:
        return json.loads(STATE.read_text())
    except (OSError, ValueError):
        return {}


def save_state(state):
    STATE.parent.mkdir(parents=True, exist_ok=True)
    STATE.write_text(json.dumps(state, indent=2) + "\n")


def record(code, fraction, now=None):
    state = load_state()
    state[str(code)] = {"fraction": fraction, "at": (now or datetime.now(timezone.utc)).isoformat()}
    save_state(state)


def restart_wait(code):
    state = load_state()
    if state.get(str(code), {}).pop("live_at", None):
        save_state(state)


def step_started(code, fraction, review, now):
    """When this step was first seen published, noting it if this is the first time; None while it is not."""
    state = load_state()
    entry = state.get(str(code), {})
    same = abs(entry.get("fraction", -1) - fraction) < 1e-6
    if review != "PUBLISHED":
        # Seen held after being seen live: the next publication starts the wait again.
        if review in UNPUBLISHED:
            restart_wait(code)
        return None
    if same and "live_at" in entry:
        return datetime.fromisoformat(entry["live_at"])
    state[str(code)] = {**(entry if same else {"fraction": fraction}), "live_at": now.isoformat()}
    save_state(state)
    return now


def production_releases(token):
    from play_rollout import call
    edit = call(token, "POST", f"{API}/edits")["id"]
    try:
        return call(token, "GET", f"{API}/edits/{edit}/tracks/production").get("releases", [])
    finally:
        try:
            call(token, "DELETE", f"{API}/edits/{edit}")
        except BaseException:
            pass


def listed_releases(token):
    """releases.list's answer, the only one that says whether a change is published; empty when it fails."""
    from play_rollout import PlayError, call
    try:
        return call(token, "GET", f"{API}/tracks/production/releases").get("releases", [])
    except PlayError as e:
        print(e.code, file=sys.stderr)
        return []


def staged_step(releases, listed, now):
    """What the gate knows of the staged release without Play vitals; None when nothing is staged.

    `releases` is the edit's production releases, `listed` releases.list's answer (empty when unread). Notes in STATE
    a halt, or the first sight of a published step."""
    for halted in (r for r in releases if r.get("status") == "halted"):
        restart_wait(max(int(c) for c in halted["versionCodes"]))
    release = next((r for r in releases if r.get("status") == "inProgress"), None)
    if release is None:
        return None
    codes = {str(c) for c in release["versionCodes"]}
    code, fraction = max(codes, key=int), release["userFraction"]
    done = [r for r in releases if r.get("status") == "completed"]
    previous = str(max(int(c) for r in done for c in r["versionCodes"])) if done else None
    review = review_of(listed, codes)
    return {"code": code, "fraction": fraction, "previous_code": previous, "review": review,
            "since": step_started(code, fraction, review, now)}


def before_vitals(step, now):
    """evaluate's answer for healthy rates: unless it is "due", the vitals need not be read."""
    return evaluate(step["fraction"], step["since"], now, (0.0, 0.0), None, step["review"])


def decide(step, rates, now):
    """(status, reasons, new, previous) for `rates`, as play_vitals.rates_by_code answers."""
    def rate(c):
        return (rates["crash"].get(c), rates["anr"].get(c)) if c else (None, None)

    new, previous = rate(step["code"]), rate(step["previous_code"])
    return (*evaluate(step["fraction"], step["since"], now, new, previous, step["review"]), new, previous)


def check():
    import play_vitals
    from google.auth.transport.requests import Request
    from google.oauth2 import service_account
    creds = service_account.Credentials.from_service_account_info(
        play_vitals.service_account_info(), scopes=["https://www.googleapis.com/auth/androidpublisher"])
    creds.refresh(Request())
    releases = production_releases(creds.token)
    listed = listed_releases(creds.token) if any(r.get("status") == "inProgress" for r in releases) else []
    now = datetime.now(timezone.utc)
    step = staged_step(releases, listed, now)
    if step is None:
        print("no staged production release: nothing to roll out")
        return 1
    status, reasons, new, previous = decide(step, play_vitals.rates_by_code(), now)
    print(f"production {step['code']} at {step['fraction'] * 100:g}%, previous {step['previous_code'] or 'none'}")
    print(f"play: crash {play_vitals.pct(new[0])} ANR {play_vitals.pct(new[1])}"
          f" (previous {play_vitals.pct(previous[0])} / {play_vitals.pct(previous[1])})")
    print("Sentry: unavailable")
    for reason in reasons:
        print(f"{'!' if status == 'blocked' else '-'} {reason}")
    print({"due": "DUE", "blocked": "NOT DUE", "unknown": "UNKNOWN"}[status])
    return {"due": 0, "blocked": 1, "unknown": 2}[status]


def main():
    sys.dont_write_bytecode = True
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("check")
    r = sub.add_parser("record")
    r.add_argument("--code", required=True)
    r.add_argument("--fraction", type=float, required=True)
    a = p.parse_args()
    if a.cmd == "record":
        record(a.code, a.fraction)
        return
    try:
        sys.exit(check())
    except (RuntimeError, SystemExit) as e:
        if isinstance(e, SystemExit) and isinstance(e.code, int):
            raise
        print(f"error: {getattr(e, 'code', e)}", file=sys.stderr)
        sys.exit(2)


if __name__ == "__main__":
    main()
