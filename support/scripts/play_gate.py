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
Dwell starts when `record` last noted the step, else at the commit time of the v<code> tag. Credentials as play_vitals.py.
"""
import argparse
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

PACKAGE = "com.simplecityapps.shuttle"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
STATE = Path(os.environ.get("SHUTTLE2_ROLLOUT_STATE", Path.home() / ".config/shuttle2/rollout-steps.json"))
# current fraction -> (next fraction or "complete", minimum dwell at the current one)
STEPS = {0.05: (0.2, timedelta(hours=24)), 0.2: (0.5, timedelta(hours=48)), 0.5: ("complete", timedelta(hours=48))}
MAX_CRASH = 0.0109
MAX_ANR = 0.0047
MAX_CRASH_WORSE = 0.003


def step_for(fraction):
    for known, step in STEPS.items():
        if abs(known - fraction) < 1e-6:
            return step
    return None


def evaluate(fraction, since, now, new, previous):
    """(status, reasons): status is "due", "blocked" or "unknown".

    new and previous are (crash, anr) rates, None while Play has no data; since is when the fraction went live."""
    step = step_for(fraction)
    if step is None:
        return "unknown", [f"no step defined after {fraction * 100:g}%"]
    nxt, dwell = step
    reasons, unknown = [], []
    if since is None:
        unknown.append("dwell start unknown (no recorded step and no tag)")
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


def record(code, fraction, now=None):
    state = load_state()
    state[str(code)] = {"fraction": fraction, "at": (now or datetime.now(timezone.utc)).isoformat()}
    STATE.parent.mkdir(parents=True, exist_ok=True)
    STATE.write_text(json.dumps(state, indent=2) + "\n")


def step_started(code, fraction):
    entry = load_state().get(str(code))
    if entry and abs(entry["fraction"] - fraction) < 1e-6:
        return datetime.fromisoformat(entry["at"])
    if entry or abs(fraction - 0.05) > 1e-6:
        return None  # a later step than the tag: only a record can say when it began
    tag = subprocess.run(["git", "log", "-1", "--format=%cI", f"v{code}"], capture_output=True, text=True)
    return datetime.fromisoformat(tag.stdout.strip()) if tag.returncode == 0 and tag.stdout.strip() else None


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


def check():
    import play_vitals
    from google.auth.transport.requests import Request
    from google.oauth2 import service_account
    creds = service_account.Credentials.from_service_account_info(
        play_vitals.service_account_info(), scopes=["https://www.googleapis.com/auth/androidpublisher"])
    creds.refresh(Request())
    releases = production_releases(creds.token)
    staged = [r for r in releases if r.get("status") == "inProgress"]
    if not staged:
        print("no staged production release: nothing to roll out")
        return 1
    release = staged[0]
    code = str(max(int(c) for c in release["versionCodes"]))
    fraction = release["userFraction"]
    done = [r for r in releases if r.get("status") == "completed"]
    prev_code = str(max(int(c) for r in done for c in r["versionCodes"])) if done else None
    rates = play_vitals.rates_by_code()

    def rate(c):
        return (rates["crash"].get(c), rates["anr"].get(c)) if c else (None, None)

    new, previous = rate(code), rate(prev_code)
    since = step_started(code, fraction)
    status, reasons = evaluate(fraction, since, datetime.now(timezone.utc), new, previous)
    print(f"production {code} at {fraction * 100:g}%, previous {prev_code or 'none'}")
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
