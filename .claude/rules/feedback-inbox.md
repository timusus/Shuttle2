---
paths:
  - "support/scripts/feedback-inbox*"
  - "support/scripts/launchd/*feedback-inbox*"
---

# Feedback inbox

`support/scripts/feedback-inbox` turns Play reviews and the `music` and `general` Discord channels into `feedback`
issues through a headless `worker`; sources, watermarks, `--dry-run` and `--since` are in its header. Test it with
`support/scripts/feedback-inbox_test.sh`.

`support/scripts/launchd/install-feedback-inbox.sh` installs the daily agent `com.simplecity.music-feedback-inbox`, which
runs the main checkout's script. Check it with `launchctl print gui/$(id -u)/com.simplecity.music-feedback-inbox`.

This repo is public, so the digest (kept in `~/.local/state/shuttle2/feedback-inbox/`, never committed) carries no name,
id, mention, address or phone number, and a final guard stops the run if one survives. Redaction only knows the names of
people who posted or were mentioned in the window, and ones introduced with "I'm ...", so a name typed about anyone else
gets through: the triage must never repeat one.
