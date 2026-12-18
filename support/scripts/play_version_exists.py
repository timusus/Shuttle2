#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Reports whether Play holds an uploaded bundle with the given version code.

  play_version_exists.py --package P --version-code N

Exit 0 = uploaded, 1 = absent, 2 = any error. Credentials as play_rollout.py. Opens an edit only to
list bundles and always deletes it unsent.
"""
import argparse
import os
import sys

from play_rollout import API, call


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--package", required=True)
    p.add_argument("--version-code", required=True, type=int)
    a = p.parse_args()

    try:
        from google.auth.transport.requests import Request
        from google.oauth2 import service_account

        path = os.environ.get("PLAY_CREDENTIALS_FILE")
        if not path:
            sys.exit("error: PLAY_CREDENTIALS_FILE is not set")
        creds = service_account.Credentials.from_service_account_file(
            path, scopes=["https://www.googleapis.com/auth/androidpublisher"])
        creds.refresh(Request())
        token = creds.token

        base = f"{API}/{a.package}"
        edit = call(token, "POST", f"{base}/edits")["id"]
        try:
            bundles = call(token, "GET", f"{base}/edits/{edit}/bundles").get("bundles", [])
        finally:
            try:
                call(token, "DELETE", f"{base}/edits/{edit}")
            except BaseException:
                pass
    except SystemExit as e:
        # call() and the guards exit with a message; any failure here is exit 2.
        if e.code not in (0, None):
            print(e.code, file=sys.stderr)
        sys.exit(2)
    except Exception as e:
        print(f"error: {e}", file=sys.stderr)
        sys.exit(2)

    sys.exit(0 if any(b.get("versionCode") == a.version_code for b in bundles) else 1)


if __name__ == "__main__":
    main()
