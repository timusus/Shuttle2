---
paths:
  - "support/scripts/release-compare.sh"
  - "support/scripts/lib/release-compare*"
  - "support/scripts/upgrade-check.sh"
  - "support/maestro/release-compare/**"
  - "support/maestro/upgrade-check/**"
---

# Release comparison and upgrade check

Both scripts document their options, device setup and output in their headers (`--help`). What the headers don't say:

- **`release-compare.sh`:** start it alone with `detach start`, with no worker; a worker is only for editing flows. The caches don't
  see changes to the Emby library: pass `--fresh` and `--refresh-old` after changing it.
- On the local AVD always use `adb -s emulator-5554`, since a phone may be attached. Park its seeded music outside
  `/sdcard/Music` before `new`'s setup (the folder needs a `.nomedia`), then put it back and run `adb emu kill` at the end.
- Pairs must stay fair: albums in grid on both versions, album detail reached through search on both.
- Maestro flows only navigate, selecting by visible text, content description or resource id; the script owns the capture.
