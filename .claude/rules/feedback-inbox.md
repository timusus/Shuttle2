---
paths:
  - "support/scripts/feedback-inbox*"
  - "support/scripts/launchd/*feedback-inbox*"
---

# Feedback inbox

`support/scripts/feedback-inbox` turns Play reviews and the `music` and `general` Discord channels into `feedback`
issues; its header has the sources and flags. Test it with `support/scripts/feedback-inbox_test.sh`.

The model has no tools and no MCP servers, and only returns JSON: it reads strangers' text and this repo is public, so
any tool (a file read, `gh --body-file <path>`, `--repo <other>`) could be talked into publishing something. Keep it
that way. The script validates each item (`feedback-inbox-check.jq`) and alone runs `gh`. Whether an existing issue
already covers a report is not the model's call: for issues the script wrote to, `filed.json` in the state directory says
which reports went there, and no new issue is opened for one of them; for others, the issue's dates and the entries' timestamps decide.

Every entry must end up filed, commented, skipped with a reason (`skipped-<date>.jsonl`), dropped with a log line or held
(`held-<date>.json`). Held items, an unread source and any other failure exit non-zero and send one Houston message,
which holds counts, source names and paths only. It pushes only when two runs in a row fail, once until a run works;
held items alone never push. A person files or discards what is held.

`support/scripts/launchd/install-feedback-inbox.sh` installs the daily agent `com.simplecity.music-feedback-inbox`, which
runs the main checkout's script. Check it with `launchctl print gui/$(id -u)/com.simplecity.music-feedback-inbox`.

The digest (kept in `~/.local/state/shuttle2/feedback-inbox/`, never committed) carries no name, id, mention, address,
phone number or credential, and a final guard drops any entry where one survives: one message must never stop the job.
The patterns are shared with the outgoing check (`feedback-inbox-names.jq`); add cases for a new one, and ordinary text
it must leave alone, to `feedback-inbox_patterns_test.jq`. Both only know the names of people who posted or were
mentioned in the window, and ones introduced with "I'm ...", so a name typed about anyone else can get through.
