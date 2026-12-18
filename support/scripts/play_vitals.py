#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""User-perceived crash and ANR rate per version code from the Play Developer Reporting API. Read-only.

  play_vitals.py [--code N] [--json]

Prints the newest codes (or just N) as `code: crash / ANR`, 7-day user-weighted. Credentials: the service-account
JSON file named by PLAY_CREDENTIALS_FILE, else `secret get shuttle2 GOOGLE_SERVICE_ACCOUNT`.
"""
import argparse
import json
import os
import subprocess
import tempfile
import urllib.error
import urllib.request
from datetime import datetime, timedelta
from pathlib import Path

PACKAGE = "com.simplecityapps.shuttle"
VITALS_API = "https://playdeveloperreporting.googleapis.com/v1beta1/apps"
VITALS_SETS = {"crash": ("crashRateMetricSet", "userPerceivedCrashRate7dUserWeighted"),
               "anr": ("anrRateMetricSet", "userPerceivedAnrRate7dUserWeighted")}
SCOPE = "https://www.googleapis.com/auth/playdeveloperreporting"


def service_account_info():
    path = os.environ.get("PLAY_CREDENTIALS_FILE")
    if path:
        return json.loads(Path(path).read_bytes())
    # A file-valued secret: only --file gives back the bytes that were stored.
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "play.json"
        secret = subprocess.run(["secret", "get", "shuttle2", "GOOGLE_SERVICE_ACCOUNT", "--file", str(out)],
                                capture_output=True, timeout=30)
        if secret.returncode != 0:
            raise RuntimeError("secret GOOGLE_SERVICE_ACCOUNT unavailable")
        return json.loads(out.read_bytes())


def play_reporting(method, url, body=None):
    """One Play Developer Reporting API call as JSON; raises RuntimeError with the API's own message."""
    from google.auth.transport.requests import Request
    from google.oauth2 import service_account
    creds = service_account.Credentials.from_service_account_info(service_account_info(), scopes=[SCOPE])
    creds.refresh(Request())
    headers = {"Authorization": f"Bearer {creds.token}", "Content-Type": "application/json"}
    req = urllib.request.Request(url, method=method, headers=headers, data=json.dumps(body).encode() if body else None)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            why = json.loads(e.read())["error"]["message"]
        except (ValueError, KeyError, TypeError):
            why = ""
        raise RuntimeError(f"HTTP {e.code} {why}".strip())


def latest_by_code(rows, metric):
    """{versionCode: newest value of metric} from a metricSet:query answer."""
    newest = {}
    for row in rows:
        code = next((d.get("stringValue") or d.get("int64Value") for d in row.get("dimensions", [])
                     if d.get("dimension") == "versionCode"), None)
        value = next((m["decimalValue"]["value"] for m in row.get("metrics", []) if m.get("metric") == metric), None)
        t = row["startTime"]
        day = (t["year"], t["month"], t["day"])
        if code and value is not None and (code not in newest or day > newest[code][0]):
            newest[code] = (day, float(value))
    return {c: v for c, (_, v) in newest.items()}


def rates_by_code(api=play_reporting, days=14):
    """{"crash": {code: rate}, "anr": {code: rate}} user-perceived, 7-day user-weighted.

    Daily data lags about a day: the query ends at the freshness Play reports."""
    found = {}
    for key, (kind, metric) in VITALS_SETS.items():
        name = f"{VITALS_API}/{PACKAGE}/{kind}"
        fresh = next(f["latestEndTime"] for f in api("GET", name)["freshnessInfo"]["freshnesses"]
                     if f["aggregationPeriod"] == "DAILY")
        end = datetime(fresh["year"], fresh["month"], fresh["day"])
        start = end - timedelta(days=days)
        zone = fresh.get("timeZone") or {"id": "America/Los_Angeles"}

        def when(d):
            return {"year": d.year, "month": d.month, "day": d.day, "timeZone": zone}

        rows = api("POST", f"{name}:query", {
            "dimensions": ["versionCode"], "metrics": [metric],
            "timelineSpec": {"aggregationPeriod": "DAILY", "startTime": when(start), "endTime": when(end)}})
        found[key] = latest_by_code(rows.get("rows", []), metric)
    return found


def pct(v):
    return "n/a" if v is None else f"{v * 100:.2f}%"


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--code")
    p.add_argument("--json", action="store_true")
    a = p.parse_args()
    rates = rates_by_code()
    codes = [a.code] if a.code else sorted(set(rates["crash"]) | set(rates["anr"]), key=int, reverse=True)[:5]
    if a.json:
        print(json.dumps({c: {"crash": rates["crash"].get(c), "anr": rates["anr"].get(c)} for c in codes}))
        return
    print("Play user-perceived rates, 7-day user-weighted (version code: crash / ANR)")
    for code in codes:
        print(f"  {code}: {pct(rates['crash'].get(code))} / {pct(rates['anr'].get(code))}")


if __name__ == "__main__":
    main()
