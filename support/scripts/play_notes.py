#!/usr/bin/env -S uv run --quiet --script
# /// script
# dependencies = ["google-auth", "requests"]
# ///
"""Play "What's new" text: derive it from changelog.json and set it on the tracks serving a build.

  play_notes.py derive (--version-code N | --version-name V)         print the en-US text (no credentials)
  play_notes.py set --package P --version-code N [--tracks a,b] [--dry-run]

derive picks the most user-visible lines (features, then improvements, then fixes) that fit in 500 characters.
set rewrites releaseNotes on every track already serving N in one edit; --dry-run deletes the edit unsent.
Credentials: PLAY_CREDENTIALS_FILE (the `play` script writes it).
"""
import argparse
import json
import os
import re
import sys
from pathlib import Path

from play_rollout import API, NOT_SENT_EXIT, PlayError, Refusal, call, commit_edit, same_state, show

LIMIT = 500
LANGUAGE = "en-US"
TRACKS = ("internal", "alpha", "beta", "production")
CHANGELOG = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/changelog.json"
SENTENCE_CAP = 140


def version_name(code):
    m = re.fullmatch(r"(\d\d)(\d\d)(\d\d)\d\d", str(code))
    return f"20{m.group(1)}.{m.group(2)}.{m.group(3)}" if m else None


def short_line(text):
    """One bullet: credits dropped, long items cut to their first sentence."""
    text = re.sub(r"\s*\((?:thanks|credit)[^)]*\)", "", " ".join(text.split()))
    first = re.split(r"(?<=[.!?])\s", text, maxsplit=1)[0]
    return first if len(text) > SENTENCE_CAP else text


def select_notes(entry, limit=LIMIT):
    """Plain-text bullets from the entry, most user-visible first, never longer than limit characters."""
    lines = [short_line(t) for key in ("features", "improvements", "fixes") for t in entry.get(key, []) if t.strip()]
    picked = []
    for line in lines:
        candidate = "\n".join(f"- {x}" for x in picked + [line])
        if len(candidate) <= limit:
            picked.append(line)
    if not picked and lines:
        return f"- {lines[0]}"[:limit - 1].rstrip() + "…"
    return "\n".join(f"- {x}" for x in picked)


def entry_for(version, changelog=CHANGELOG):
    for e in json.loads(Path(changelog).read_text()):
        if e.get("versionName") == version:
            return e
    return None


def notes_for_code(code, changelog=CHANGELOG):
    """The notes text for a version code, or None when changelog.json has no entry for its day."""
    name = version_name(code)
    entry = entry_for(name, changelog) if name else None
    return select_notes(entry) if entry else None


def release_notes(text):
    return [{"language": LANGUAGE, "text": text}]


def with_notes(releases, code, text):
    """Releases with the notes set on the one carrying code; (new list, changed)."""
    out, changed = [], False
    for r in releases:
        if str(code) in r.get("versionCodes", []) and r.get("releaseNotes") != release_notes(text):
            r = {**r, "releaseNotes": release_notes(text)}
            changed = True
        out.append(r)
    return out, changed


def authenticate():
    from google.auth.transport.requests import Request
    from google.oauth2 import service_account

    path = os.environ.get("PLAY_CREDENTIALS_FILE")
    if not path:
        sys.exit("error: PLAY_CREDENTIALS_FILE is not set")
    creds = service_account.Credentials.from_service_account_file(
        path, scopes=["https://www.googleapis.com/auth/androidpublisher"])
    creds.refresh(Request())
    return creds.token


def cmd_set(a):
    text = notes_for_code(a.version_code)
    if text is None:
        sys.exit(f"error: no changelog.json entry for {version_name(a.version_code)}")
    tracks = [t for t in a.tracks.split(",") if t] if a.tracks else list(TRACKS)
    token = authenticate()
    base = f"{API}/{a.package}"
    edit = call(token, "POST", f"{base}/edits")["id"]
    committed = False
    try:
        todo = {}
        for t in tracks:
            current = call(token, "GET", f"{base}/edits/{edit}/tracks/{t}").get("releases", [])
            new, changed = with_notes(current, a.version_code, text)
            serving = any(str(a.version_code) in r.get("versionCodes", []) for r in current)
            if serving:
                show(f"{t} serves {a.version_code}", new)
            if changed:
                todo[t] = new
        print(f"notes ({len(text)} chars):\n{text}")
        if not todo:
            print("nothing to change: every track serving the build already has these notes")
            return
        print(f"would set notes on: {','.join(todo)}" if a.dry_run else f"setting notes on: {','.join(todo)}")
        if a.dry_run:
            print("dry run: edit deleted unsent")
            return
        for t, rels in todo.items():
            call(token, "PUT", f"{base}/edits/{edit}/tracks/{t}", {"track": t, "releases": rels})
        try:
            sent = commit_edit(token, base, edit)
        except BaseException as e:
            committed = not (isinstance(e, PlayError) and e.status is not None and 400 <= e.status < 500)
            print(e.code if isinstance(e, SystemExit) else f"error: {type(e).__name__}: {e}", file=sys.stderr)
            sys.exit(4 if committed else 1)
        committed = True
        if not sent:
            sys.exit(NOT_SENT_EXIT)
        print("committed")
    finally:
        if not committed:
            try:
                call(token, "DELETE", f"{base}/edits/{edit}")
            except BaseException:
                pass


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    d = sub.add_parser("derive")
    g = d.add_mutually_exclusive_group(required=True)
    g.add_argument("--version-code", type=int)
    g.add_argument("--version-name")
    s = sub.add_parser("set")
    s.add_argument("--package", required=True)
    s.add_argument("--version-code", type=int, required=True)
    s.add_argument("--tracks")
    s.add_argument("--dry-run", action="store_true")
    a = p.parse_args()
    if a.cmd == "derive":
        name = a.version_name or version_name(a.version_code)
        entry = entry_for(name) if name else None
        if not entry:
            sys.exit(f"error: no changelog.json entry for {name}")
        print(select_notes(entry))
        return
    try:
        cmd_set(a)
    except Refusal as e:
        sys.exit(f"error: {e}")


if __name__ == "__main__":
    main()
