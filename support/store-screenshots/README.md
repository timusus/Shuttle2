# Store screenshots

Builds a demo library with real album, artist and track names, treated covers and silent audio,
then stages and captures the Play store phone screens on an emulator lane. Everything it makes
goes under `build/store-art/` and is never committed.

## Rerun

From the repo root:

```bash
support/store-screenshots/fetch-art.sh             # Cover Art Archive fronts + MusicBrainz track lists
uv venv build/store-art/venv && VIRTUAL_ENV=build/store-art/venv uv pip install pillow numpy
build/store-art/venv/bin/python support/store-screenshots/treat-art.py --sheet
# check build/store-art/check/ (contact sheets): drop covers with legible text or faces from albums.tsv

support/scripts/remote-emu.sh start                # lease a lane (emulator-check skill), debug APK installed
eval "$(support/scripts/remote-emu.sh env)"
support/store-screenshots/make-library.sh          # generate, push, scan and import (~7 min push)
support/store-screenshots/capture.sh --seed        # seed plays and favourites once, then all slots
support/store-screenshots/capture.sh 3 6           # retake single slots; never --seed twice
```

`--seed` plays tracks through to their end (that is what counts a play) and stars five of them.
A second `--seed` doubles the plays and toggles those favourites off, so after a fresh import
seed once, then retake slots without it.

## What capture.sh stages

| Slot | Screen |
|------|--------|
| 1 | Now playing: Let It Happen, FLAC line, 1:30 in |
| 2 | Sources, the "Connect a server" sheet; no server is configured |
| 3 | Library, Albums sorted by Year (first tiles have varied hues) |
| 6 | Queue playing from Favorites |
| 7 | Home (Recently added, Genre picks) |
| 8 | Sleep timer at 30 min, "Let the last song finish" on |
| eq | Equalizer, kept as evidence of the clipped bands, not a store slot |

Slots 4 (downloads) and 5 (Cast or Android Auto) can't be captured on a lane: downloads need
a remote server, and there is no Cast device or head unit.

## Rules

- Keep the lane's network off (capture.sh disables wifi and data). Online, the app fetches real
  artist photos, which show faces.
- The status bar uses SystemUI demo mode at 9:41. The script stops the Gnirehtet VPN and snoozes
  Safety Center's "no screen lock" notification, whose shield icon demo mode still shows.
- Never fake UI: every screen is the app as it runs.

## Fallback art

If a cover draws a takedown, drop its row from `albums.tsv` and rerun. To remove all real
covers, use the generated art library instead (`support/scripts/seed-test-media.sh library`, art from
`support/scripts/generate-fake-artwork.py`).
