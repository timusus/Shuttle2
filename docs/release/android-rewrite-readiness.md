# Android rewrite readiness

Living checkpoint for shipping the rewrite (main) to Play closed testing, then staged production. A new session resumes
from here. Started 2026-12-18.

## State (2026-12-18)

| Track | Release | Audience |
|---|---|---|
| Internal | 2026.12.17 (26121701, hotfix line) | Dev Team list (3) |
| Closed "alpha" | 2026.12.17 in review; 2026.11.03 live | 362 active testers (lists: Shuttle 2 Alpha 461, others small) |
| Open "beta" | 2026.12.17 in review; 2026.11.03 live | 9,940 active testers |
| Production | 2026.11.19 (26111901) 100%; 2026.12.17 staged, in review | 5,592 installs/period; rating 3.89 (28 d) |

- Every track carries the 1.0.x hotfix line (`origin/hotfix/2026-11-trial`, tags v26110301, v26111901, v26121701). Main's
  newest tag is v26101301; main is 410 commits past it. The rewrite's first tag must be above 26121701.
- Production vitals (28 d): user-perceived crash 0.10%, ANR 0.00%. This is the baseline the rewrite is gated against.
- Pre-launch report 26121701: 0 stability, 0 performance, 40 accessibility issues (1 device).
- Main has no code change since ~2026-11-19; nothing in flight.
- Sentry: `scripts/health-status` reads crash data with the Keychain entry `houston-server/SENTRY_READ_TOKEN_SHUTTLE2`, which
  works for org `shuttle2`. `shuttle2/SENTRY_AUTH_TOKEN` is upload-only (403 on issues).

## Migration surface (1.0.10 / hotfix → main)

- Room 40 → 62 through explicit migrations; `LegacyReleaseUpgradeTest` covers library, playlists, play counts,
  favourites from a schema-40 db. Same `<package>_preferences` file; theme, EQ, replay gain, server credentials
  (`ServerCredentialStore` prefixes) carried; Pro seeded as `LegacyLifetime` from `appPurchasedDate`; legacy SKUs accepted.
- Not read on main: `has_onboarded` (re-onboarding risk), `widget_dark_mode`, `playlist_ignore_duplicates`,
  `pref_media_last_rescan_date`. Promo codes and the device-registered trial are gone: those users get a fresh trial.
- #1025: legacy SAF songs and their playlist entries are deleted when storage permission is declined on first import.
- `upgrade-check.sh` covers debug builds, MediaStore library, a playlist, a favourite, the theme. Not covered: release
  (R8) builds, remote providers, Pro/trial state, EQ/replay gain, excluded folders, play counts, first-launch screens.
- Hotfix fixes not on main: Plex failing-library isolation, EQ output-format snapshot, started-service tracking,
  widget icon sync, crash guards (song info, onboarding, double-tap nav). Each needs a check against main's code.

## Plan

See "Plan" in the session report; phases and status are tracked below.

| Phase | Status |
|---|---|
| 0 Port podcasts tooling: play promote/rollout/vitals gate; release smoke + R8/Sentry checks | running |
| 1 State read (issues, docs, Play, Sentry, hotfix diff) | done except Sentry |
| 2 Smoke on emulator (release build) | pending |
| 3 Migration: extended upgrade-check (release builds, providers, Pro/trial, EQ, folders, first launch) | pending |
| 4 Screenshots + critique | pending |
| 5 Triage, labels, go/no-go | draft |
| 6 Fix loop | pending |

## Go/no-go

Closed testing (alpha, 362 testers):
- No open `release:beta-blocker` issue.
- Extended upgrade check green on release-signed builds; release smoke green; Sentry mapping upload verified.
- Owner: data-safety form, store products/prices (#983) correct for the new SKUs while legacy SKUs still grant Pro.

Production 5%: alpha ≥ 7 days on the build, ≥ 100 alpha users on it, Sentry crash-free users ≥ 99.0%, Play crash
< 0.5% and ANR < 0.3% for the version code, zero migration-failure or lost-Pro reports, no open
`release:prod-blocker`.

Each step (5% → 20% 24 h, 20% → 50% 48 h, 50% → 100% 48 h): Play crash ≤ baseline + 0.3 pp and < 1.09%, ANR < 0.47%,
no new Sentry issue with ≥ 3 users unexplained, 7-day rating not below 3.6, no rise in "lost my library/Pro" reviews.
Halt (not roll back: Play can't) on any breach; fix forward with a new version code.

Advisor amendments (adopted): alpha, then open beta (9,940 testers, so gate it like production), then production.
Hold 5% for 72 h (Play vitals lag at ~280 users). Replace the rating floor with "at most one lost-library/lost-Pro
report". Add a lost-Pro gate: Pro share in `entitlementResolved` among upgraders vs the 1.0.x paid share. There is no
way back: the 1.0.x release build recreates a newer database empty (`fallbackToDestructiveMigration` at `v26121701`),
so any 1.0.x build with a higher version code wipes the library of everyone on the rewrite (schema 64), beta testers
included. Halting is the only brake.

## Findings log

- 2026-12-18 baseline `upgrade-check.sh` (debug 1.0.10 → main c7c424e03): upgraded in place PASS, library PASS,
  playlist FAIL was a stale Maestro flow (9fe0385a8, queued): all 7 checks now PASS. Side finding: on Library >
  Playlists the auto playlists fill the first screen, so an upgrader's own playlists sit below the fold (#1125).
- Release smoke (minified, 5e1625d92, queued) PASS: headless service, cold start, relaunch, import, play. #1124: no
  R8 keep rules for ktaglib (passes by luck).
- Advisor: `has_onboarded` is fine (Welcome only when `previous_version_code == -1`; the hotfix writes it). Promo
  codes were Play purchases of the legacy SKUs (resolve to Pro). Device-trial users get a fresh 14-day trial on first
  server stream/Auto/ReplayGain; expired-trial server users hard-lock on day 15 (say it in "What's new").
- Pro on upgrade (code review, owner declined the phone test): safe. All five 1.0.x SKUs (2 INAPP, 3 SUBS) map to
  Pro (`ProductIds.kt:18-38`); `app_purchased_date` is read from the same prefs file/key/type; the offline seed holds
  7 days; query errors, failed connections and empty updates keep the cache; no reflection, so R8 is not a risk.
  Caveat (same as 1.0.x): a successful Play answer with zero purchases (wrong active Google account) revokes Pro until
  the right account answers or Restore. No Play answer for >7 days makes Pro features Undecided.
- First import over a 1.0.10 library (#1025 items 1/3/4, queued): declining the media permission keeps legacy SAF
  songs and their playlist entries (matched by document URI); granting later moves them to file paths with the same
  ids. Real-provider test over a schema-40 DB. Fixed: a malformed saved-queue entry crashed the restore
  (`SavedQueue`, now skipped). Item 2 (remote reimport over legacy rows) still open.
- #1084 (queued): renderer-side; Mac passes, Linux dark boards diff 0.205%, Linux tolerance raised 0.16%→0.25%.
  #1124 (queued): explicit R8 keeps for KTagLib/Metadata/AudioProperties; `check-r8-jni-keeps` OK.
- Hotfix audit (14 hotfix-only commits): all fixed on main or not applicable, except Plex failing-library
  isolation (5560b32bd). Main fails the whole sync on one bad library (no deletes, no new songs). Decided: partial
  failure upserts the healthy libraries, deletes nothing, reports the failure; 452b2a0be. Review: no delete path, but it marked the whole server unreachable,
  foreground syncs hid it, and broken-library syncs wasted a second listing and retried; fixed in ea24d16b0 and
  4b1fc4a3f (server stays reachable, status names the failed library, no retry or wasted listing); queued.
  Not audited: double-tap duplicate destinations in Navigation 3 (add to the smoke pass).
- New dataSync foreground service (downloads) may need a Play FGS declaration; data safety must cover Sentry +
  PostHog before alpha review.
- Sentry unreadable: token is upload-only and Chrome isn't signed in.

## Triage

Draft: `tmp/triage-draft.md` (86 open: 5 A, 4 B, 57 C, 20 D). Advisor moves: #1084 C→A (land stalls); #1095 item 2
C→B; #1025 split (permission-declined + saved-queue A, remote reimport A as JVM test); #983 split (legacy SKUs grant
Pro = A, listing/prices = B); #1121 B→C; #527 B→C; #382/#380 are trackers, unbucketed. Closed-testing device gate
is the smoke set only: upgrade pass, legacy restore, non-Pro trial/paywall on release build, local play, server play,
background notification, Auto connect, Cast. The other ~350 device checks are B, covered by testers.

## Next steps

State as of 2026-12-18 evening (jobs in `tmp/orch/jobs`, `detach status <slug>`):

1. Queued to land (`.claude/land-logs/drain.log`): telemetry-keys, playlists-fold (#1125), remote-reimport,
   smoke-pass, sentry-hardening, new-design-card (redesign notice card + `rewrite_launched` upgrade marker),
   posthog-events (identify, activation once per install, capped failures).
2. Running: `startup-anr-fixups` (worktree startup-anr: Downloads deadlock, InstallDefaults before Telemetry for
   headless consent, Cast flag; then Opus re-review, then queue); `store-art-capture`; `r8-smoke` (minified
   benchmarkRelease end to end on a lane, public Jellyfin/Navidrome demos, keep-rule fixes →
   `docs/testing/r8-release-smoke.md`).
3. Release prep, after the queue lands and before tagging: regenerate the Baseline Profile
   (`./gradlew :android:app:generateReleaseBaselineProfile`; committed one is from 2026-10-05, pre-rewrite UI) and commit
   it; then `/deploy-android` up to the upload, and ask the owner.
4. Device work, one lane job at a time: smoke checks 4-5 + Emby/Jellyfin on the owner's server; release-compare old
   build; Fable critique; startup-ANR checks (Auto/media-button cold start, Cast resume after process death).
5. Beta-blocker candidates to check against `origin/main` log, then brief: #1069 #981 #230 #1095 item 2.
   File: eager SecureStore read in ClientIdentityModule blocks main for server users.
6. Owner: data-safety + FGS forms (saved, not submitted); privacy page deletion text; Sentry repo integration;
   #983 store steps; closed testing vs production can't be told apart by build_channel in Sentry.
7. Label issues (`release:beta-blocker`, `release:prod-blocker`, `release:after-launch`) after owner approval.

## UI/UX pass (started 2026-12-18 evening)
- The owner asked for a UI/UX pass, using the podcasts guidelines with Fable advising. The rubric is docs/design/design-language.md, the global mobile-design skill, and podcasts mobile/android/docs/COMPOSE_GUIDELINES.md (loading and sheet rules).
- Renders: 404 Roborazzi PNGs in docs/design/ are current. The worktree ux-pass is origin/main plus new-design-card, render-only, never land it.
- Two Fable reviewers are running. Their output goes to tmp/orch/ux-review-shell.md and tmp/orch/ux-review-library.md.
- Next: brief fix workers for the beta-blocker and before-beta findings, grouped by disjoint screens (at most 3 at a time), re-record shots, and show 2-4 PNGs.
- R8 smoke: pass (docs/testing/r8-release-smoke.md, queued). Streaming and downloads are untested minified because of the Pro gate, so test them on the internal-track build.
- Copies #1069/#1095: no beta blockers (comments posted). The LibraryCopiesTest:303 race is real but deferred; it needs a generation tag per snapshot.
- Telemetry #981 worker running (branch worktree-telemetry-981, based on posthog-events).
- Sentry beta vs production: filter by release version; no code change is possible (the same AAB is promoted).
- Store art: the first run hit its turn cap. The library (232 tracks, 41 treated covers) and the scripts are committed in worktree-store-art-capture. It was resumed as job store-art-resume (seed via the UI; slots 4 and 5 dropped). Bugs found: the EQ clips at the 2k band on a phone; the debug PLAY_ALL receiver sees an empty library after import.

### UI/UX pass status (2026-12-18, late evening)
- Fable reviews done: `tmp/orch/ux-review-shell.md` (3 blockers, 12 before-beta, 17 polish) and
  `tmp/orch/ux-review-library.md` (3 blockers, 15 before-beta, 16 polish).
- Fix workers running (standard tier, own worktrees): ux-player, ux-panels, ux-home-paywall.
- Briefed, launch when a slot frees: `tmp/orch/brief-ux-library.md` (includes the EQ 2k clipping bug),
  `tmp/orch/brief-ux-settings.md`.
- Deferred: upgrade/what's-new card icon and "Shuttle Music" title (wait for worktree-new-design-card to land);
  play/pause circle vs rounded-square spec (owner decision, polish).
- Landing: telemetry-keys, playlists-fold, remote-reimport, r8-smoke landed. posthog-events ejected on a Swift
  call site (fixed 391ee11e5) and re-queued with the trial_converted once-per-install guard (0dabf0a4a).
  new-design-card + sentry-hardening re-verifying in drain 73699.

### Beta build ready (2026-12-19 00:45)
- Landed on main by 3cdeba615: the UI/UX fixes (player, panels, home/paywall, library + EQ 2k clipping, settings/sources, home cards, recheck fix), the queued branches (posthog-events, sentry-hardening, new-design-card, startup-anr, store-art tooling) and the regenerated Baseline Profile (08b742228). All 6 design-review blockers were rechecked against fresh renders and pass.
- `release-android --dry-run` on 3cdeba615 passed. It built and signed `android/app/build/outputs/bundle/release/app-release.aab` (25.7 MB) with the R8 mapping (`build/outputs/mapping/release/mapping.txt`), and the R8 JNI keep check passed. The dry run took its version from the last tag (2026.10.13 / 26101301) and skipped the Sentry token, which it is built to do. The real run takes both from the new tag and from Keychain.
- Filed during the push: #1130 (PLAY_ALL empty library), #1131 (LibraryCopiesTest race), #1132 (SecureStore reads on main), #1133 (missing embedded album art), #1174 (Xcode churn in the landing worktree), #1175 (baseline-profile collect step).

**Next steps (owner):**
1. OK the internal-track upload: `/deploy-android` tags `v261219NN` on 3cdeba615 and uploads it.
2. Submit the data-safety and FGS forms (saved, not submitted).
3. Check these on a phone with the internal build: streaming (Jellyfin/Emby/Plex/Subsonic), downloads, Android Auto, media-button cold start, and the mini-player buffering state (B1) on an R8 build.
4. Before publishing the store shots, decide whether they can show real album covers and artist/album names.
5. Two open questions, both currently on their defaults: play/pause circle vs rounded square (default: keep the circle), and the mix of British and American spelling (default: leave it for beta).

### Device checks and fixes (2026-12-19)
- Jellyfin on the owner's server (192.168.50.122, container `jellyfin-s2test`, restart policy `no`): seed + import,
  remote reporting, remote playback, download, offline play in airplane mode, remove download all PASS
  (`tmp/orch/out/jellyfin/REPORT.md`).
- #1176 (voice search / debug PLAY_ALL random empty results): `getSongs` emitted `null` first, so one-shot reads
  returned an empty list at random. Fixed on main (8300c86ed, 21ac4bb70). Follow-up `worktree-song-api`: non-null
  `observeSongs`, `load*` one-shot reads, `LoadSongs` use case, a Konsist rule forbidding `first()` on repository
  reads, set-based SongIds matching. Fable review findings all fixed. Landing now. Voice-search recheck worker
  (`tmp/orch/brief-voice-recheck.md`) runs after it lands; #1130 likely closes with it.
- #1132 (SecureStore reads on main): lazy first-use reads for ClientIdentity and the Last.fm/ListenBrainz stores
  (`worktree-securestore`), landing now.
- #1177 (sleep timer layout: dark line under the status bar, cramped buttons): fixed in `worktree-sleep-timer`
  (55379ac27), queued. At 1.3x font the button labels wrap to two lines; above that the buttons stack.
- #1133 (missing embedded album art in store shots): not reproduced with the 3 affected albums on a fresh import;
  full 60-album repro running (job album-art-3).
- Android Auto: the AAOS emulator route failed (stub Android Auto, no Google account). Tested instead on the owner's
  Pixel through the DHU; see "Android Auto on the Pixel" below.
- After #1177 lands: recapture store slots 7 and 8 (new-design card dismissed in slot 7).

### Landed and closed (2026-12-19, later)
- Landed on main: song-api follow-up (b1b53d7e9..55e812720), SecureStore lazy reads (a2804b464, #1132 closed),
  sleep timer layout (548e3a5d3, #1177), XcodeGen-generated project (#1174) and the store screenshot slot 7
  card dismissal, both in 9c4bd7e15. The landing worktree now stays clean after a verify.
- #1133 closed, not planned: the full 60-album fresh install showed art on every tile (12 screens, pixel check).
- #1130 closed: fixed by #1176.
- Voice recheck on a2804b464 (`tmp/orch/out/voice-recheck/REPORT.md`): local voice/controller paths PASS first try,
  PLAY_ALL 5/5 cold (local and Emby, 11,971 songs), downloads PASS, no crashes. Two Emby cold-start failures filed:
  - #1179: a controller search during queue restore ends Paused on the restored queue (restore `load()` wins).
  - #1178: cold voice search on Emby takes ~11 s; search `load()` starts at 11.0 s though restore ends at ~2 s.
  Worker `restore-race` (hard, concurrency) is fixing #1179 test-first and checking whether #1178 shares the cause.
- Store shots retaken on main 548e3a5d3 (`tmp/orch/out/store-shots-2/`): slots 1, 2, 3, 6, 7, 8. Slot 7 is clean,
  slot 8 has no dark line.
- Remaining before the release prep: land restore-race (#1179, maybe #1178), then `/deploy-android` up to the upload.

### Cold-start search fixes (2026-12-19, afternoon)
- #1179 closed, landed in 56d6911ba: a search request no longer takes a hold once something else has started the
  service, and a hold never stops a service it didn't start (`RequestHold`, spec RS-70/RS-71). Opus review: ship.
  Device check on Emby (11,971 songs): a cold search plays the requested song, and an unresolvable id while
  playing keeps playing.
- #1178 (open), part 1 landed in 56d6911ba: scoring off the main thread, each name normalised once. Resolver
  ~7.0 s → 1.9–3.7 s. Part 2 (worktree-voice-slow-2, de821a100, queued): scores a column projection and reads
  only the winner's songs whole. Resolver 4.4–4.8 s on the emulator, now dominated by scoring. All timings
  come from the debuggable dev build, which overstates CPU cost; next is a re-measure on a non-debuggable build,
  then a scoring pass only if it still misses 2 s.
- Filed: #1180 (DUMP_STATE JSON breaks on control characters, so the search checks can't run on Emby),
  #1181 (RequestHold should use Media3's onTaskRemoved condition; a media-button stop leaves requests unheld).
  Neither blocks the beta.
- Remaining before the release prep: land voice-slow-2, settle #1178, then `/deploy-android` up to the upload.
- Update: all landed on main 878fcc07f. #1178 closed: on a non-debuggable build the median cold resolve is
  1.88 s (1.53/1.88/2.46 s, 11,971 Emby songs). #1180 closed: the dump was cut at logcat's ~4 KB line limit; the
  search checks now pass on Emby and on the local seed. #1181 part 1 landed in 5afb13050 (the issue stays open for
  the media-button stop). Filed #1182 (land blames a stale Kotlin/Native cache on the batch).
- Release prepared (2026-12-19): full verify passed on 878fcc07f (watermark there). Changelog entry 2026.12.19
  (15 features, 18 fixes, 28 improvements; 85 fragments consumed, `SINCE` = v26121901) is on main as e52240fb4.
  Tag v26121901 exists locally on e52240fb4 and is not pushed. `release-android --dry-run` built and signed the
  bundle (R8 JNI keeps OK); nothing uploaded.
- Waiting on the owner's OK for: push tag v26121901, then `release-android` (uploads 26121901 to the Play internal
  track, Dev Team list). The real run needs a clean tree: `android/.claude/settings.local.json.bak-20261216` is
  untracked in the primary checkout and must be excluded first.
- Main's changelog has no entries for the hotfix releases (2026.11.03, 11.19, 12.17); left out on purpose so
  What's New reads as the rewrite's notes.

### Android Auto on the Pixel (2026-12-19, afternoon)
Setup: Pixel 8 Pro (Android 17, Android Auto 17.5), main e52240fb4 as the `.dev` debug build, DHU 2.1 on the Mac over
`adb forward tcp:5277`. DHU 2.1's certificate has expired, so it runs through `tmp/orch/dhu/run-ft.sh` (a re-signed
copy with a `time()` interposer). Library: 23,311 rows, 18,415 songs after the copy merge (Jellyfin + local +
an unreachable Subsonic source), 35 playlists.

| Check | Result |
|---|---|
| App in the launcher, browse root | PASS |
| Artists → albums → songs → play | PASS |
| Play/pause, next/previous, shuffle, repeat, favourite | PASS |
| Queue screen | PASS |
| Albums, Playlists, More tabs | PASS |
| Playlist contents, play a song from a playlist | PASS |
| Favourites (add from now-playing appears live, remove empties it) | PASS |
| Shuffle all (18,415 songs queued) | PASS |
| Search with a small queue, play a result | PASS |
| Free tier shows "Upgrade to Shuttle Music Pro" instead of the library (#939) | PASS |
| Search with the 18,415-song queue | FAIL 3 of 3: OutOfMemoryError crash (#1194) |
| Restart with the 18,415-song queue saved | FAIL 2 of 2: listeners dead until force-stop (#1195, #1196) |

Blockers found, all with a whole-library queue (Shuffle all on a large library):
- #1194: car search loads every song whole (`MediaIdHelper.search` → `loadSongs`), twice per query. Worker
  `car-search-oom`.
- #1195: an Error thrown inside a player listener is swallowed (app scope handler, `PlayerThread`), which leaves
  Media3's `ListenerSet` mid-flush: no listener runs again in that process (session, `ItemLoader`, `QueueStore`, UI).
  The car shows a stale track and taps do nothing. Decision: such a throw is fatal (crash and restart). Worker
  `player-throw-fatal`.
- #1196: restoring a saved queue replaces changed songs one at a time; each replace publishes the whole timeline
  to the legacy session (18,415 `QueueItem`s per event), which runs the heap out and triggers #1195 on every start.
  Worker `queue-replace-batch`.
- #1197 (not a blocker once the three above land): a queued song costs about 6 KB of heap. After GC: 70.5 MB with a
  one-song queue, 179 MB with 18,415 (limit 256 MB). Heap dump: the queue holds its own 18,415 `Song` copies
  (37.7 MB), two `MediaItem`s and about five `MediaSource` wrappers per song (29 MB), and duplicate strings cost
  about 63 MB heap-wide. Order of work: intern strings at `Song` construction, re-measure, then window the player
  queue and share `Song` instances with the library.

Smaller findings: a restored queue whose first track is on an unreachable server opens the car on a full-screen
"Source error" (back recovers); after an app crash the car's search screen spins forever; browse rows have no
artwork; shuffle reads Off after "Shuffle all".

The 18,415 vs 23,311 song gap is the copy merge (heap dump: 23,311 raw, 18,415 merged), not data loss.

### Android Auto retest on ede19dd29 (2026-12-19, 16:00)
Landed: #1194 (car search ranks and caps over the in-memory library, 904438f40 + ccd49d022) and #1196 (restore
replaces a changed range in one call, db90f8304 + ede19dd29). Both diffs had an Opus review before landing. #1195
(throw in a player listener is fatal) and the first #1197 step (shared strings per read) are with workers.

The library on the Pixel shrank before the retest: 17,089 rows, 14,205 songs after the merge (see #1201 below).

| Check | Result |
|---|---|
| Restart with the 14,205-song queue saved (twice) | PASS: restored in 6.1 s, paused on the saved song, no jam |
| Car search with the whole-library queue ("rooster", "the", "sparks") | PASS 5 of 5, ranked results, no OOM, same pid |
| Play a search result (song on a reachable source) | PASS |
| Play a search result whose only copy is on the dead Subsonic source | "Source error" (test environment: nothing listens on 127.0.0.1:4533) |

Heap after a forced GC (limit 256 MB), 14,205-song queue:

| State | Live heap |
|---|---|
| Clean restart, queue restored | 138 MB |
| After a car search | 138 MB |
| After re-queueing the library | 139 MB |
| After playing one search result from the car (one-song queue) | 101 MB (about 65 MB expected) |
| Then the library queued again | 180 MB |

Findings:
- **#1201 (data loss, open):** the Jellyfin source on the Pixel went from 11,971 to 5,749 rows on a full sync at
  launch. Paging is sound (a failed or short page applies no deletes). The gaps: nothing compares the server's set
  of music libraries with the last sync, so a library missing from `/Users/{id}/Views` gives a complete-looking
  listing, and the two-strike rule deletes on the second full sync with no minimum interval. A removal cascades to
  playlist entries and pending favourites and loses play counts. Whether the server really lost a library is
  unconfirmed. The 35 playlists on the Pixel are all local with 480 entries, none empty.
- **About 40 MB is retained for the life of the process after one play-from-search from the car.** It does not grow
  with repeats. Heap dump: stock Media3 keeps old timelines (`ConnectedControllerRecord.lastSentTimeline` for two
  legacy controllers, `DefaultAnalyticsCollector.eventTimes`), and each old `MediaItem`'s tag is a `QueueEntry`
  holding its own `Song` copy, so one stale timeline pins a second copy of every song it listed (about 51 MB).
  Nothing in the app holds them. Fix direction, recorded on #1197: the queue shares `Song` instances with the
  in-memory library (or the tag carries only a key), so a stale timeline costs about 1 KB per item. Not a blocker
  for the internal track; wanted before production for libraries past about 20,000 songs.

### Reviews of the two fix branches (2026-12-19, 16:30)

- **String sharing (#1197 step 1, 140490aa5):** review found no behaviour or scope defect (equal values, a fresh
  pool per read and per Flow emission, no production caller on the default pool). Landing as is. Gap noted: no test
  that the repository read paths use the pooled mapping.
- **#1195 (2ee3db3d8):** not landed yet. The guard covered `PlayerThread.run` only. Queue changes
  (`QueueFacade.setQueue`, `addToQueue`, `addToNext`, `setShuffleMode`, `PlaybackFacade.shuffle`,
  `pauseAtEndOfItem`) call the player from a coroutine instead, so a listener `Exception` there was still logged
  and swallowed, and on the car path `SessionCallback.listenableFuture` turned it into a failed future. A second
  worker is guarding those calls and `AppPlayer.attachCast`, with a test of a listener throwing during `setQueue`.
  Side effect to know: any `Error` in an app-scope coroutine is now fatal, not only playback ones.

### Landed and retested on 6bf57dc11 (2026-12-19, 17:00)

Both fixes are on main: #1195 (07d5e3147, 13a77b8a0; closed) and string sharing (a06618507, 6bf57dc11). The first
land failed the iOS test compile on a deprecated `String(CharArray)` in the pool test; fixed and relanded.

Pixel 8 Pro, Android Auto through the Desktop Head Unit, debug build of 6bf57dc11, 14,205-song library:

| Check | Result |
|---|---|
| Restart with the 14,205-song queue saved | Pass: queue, song and position restored |
| Car search with the whole-library queue ("rooster", "bends") | Pass, no OOM, same process |
| Play from car search ("100 Round the Bends") | Pass: one-song queue, playing, artwork shown |
| Live heap, whole-library queue after a clean restart | 123 MB of 256 MB (was 138 MB) |
| Live heap, one-song queue after the big queue | 83 MB (was 101 MB) |
| Live heap, whole-library queue set again in the same process | 149 MB (was 180 MB) |
| `OutOfMemory` / `FATAL EXCEPTION` in logcat | None |

Not checked on a device: a real listener throw (unit-tested only), the `attachCast` guard, voice search, search on
the free tier, Cast resume after process death.

Open from this pass:

- **#1201 (P1):** a Jellyfin full sync on launch removed 6,222 rows on the Pixel (11,971 to 5,749). A music library
  missing from the server's list reads as a complete listing, and the two-strike hold has no minimum interval.
  Blocker for closed testing and production; held until the `DeleteGuard.kt` change in flight lands.
- **#1197 step 2:** stock Media3 keeps up to three old timelines, each pinning the queue's `Song` copies. The
  growth above (123 to 149 MB) is that. Wanted before production for libraries past about 20,000 songs.
- **#1198:** raw "Source error" in the car, repeated searches each run in full, word matches rank alphabetically.

### Full verify and release prep (2026-12-19, evening)

- Full verify on e603dd5b3 failed one of 1,364 tests (#1205): the What's new card read the version name inside the
  composable, so a local tag changed its screenshot. The version now comes from screen state (dd7585ecd).
- Full verify on dd7585ecd passed; the watermark is dd7585ecd.
- The backlog session then landed the 1.0.10 song hold (3744d9089, 573c6ee39, 922a41a28).
- Changelog: the 2026.12.19 entry gains the car search fix, the 1.0.10 song hold and the screen-reader playlist
  reorder; all fragments consumed (463fa7f9f, 4d9223968).
- Full verify on 463fa7f9f passed; it covers 4d9223968 (changelog only since).
- Tag v26121901 on 4d9223968, local only. Signed bundle built (dry run): versionCode 26121901, versionName
  2026.12.19, 27 MB, R8 JNI keep check OK. Nothing uploaded.

Next: on the owner's OK, push the tag and run `release-android` (Play internal track plus Sentry mapping). If main
has moved past 4d9223968 by then, release from the tag as built or redo the changelog, verify and tag on the new HEAD.

Open, each needing its own decision or OK:

- Upload of 2026.12.19 to the internal track (asked 2026-12-19, unanswered). Closed testing, then a staged
  production rollout (5%, 20%, 50%, 100%), each separately.
- #1201 (P1, blocks closed testing): record the library ids of the last full sync, treat a missing library as
  unavailable, add a minimum interval before the second strike. How long before a removed library's songs go is
  the owner's call. Builds on the 1.0.10 song hold now on main.
- #1197 step 2 (before production): stale Media3 timelines and shared `Song` instances. Recommendation: do this
  instead of `android:largeHeap`.
- #1198 (Android Auto small findings), #1206 (startup leftovers: secure-store read on main, Sentry's first
  milliseconds, cold-start and Cast-resume device checks).
- Before production: data safety and foreground-service forms (owner), store listing switch, #1181 part 2, #1182.
- Not checked on a device: a real listener throw, the `attachCast` guard, voice search, free-tier search, play
  counts and playlists after a real 1.0.10 upgrade.
- Owner questions still open: Jellyfin restart policy, real covers in store shots, leaving hotfix entries out of
  the changelog (recommended), removing the `startup-anr` worktree now that #1206 holds its open points
  (recommended).

Left changed by testing: on the Pixel, the `.dev` build is main 6bf57dc11 with its queue set to the whole library,
favourites empty, play counts changed, logcat buffer 16M, the Android Auto layout changed and its Play update
pending, adb forward `tcp:5277`; the Jellyfin source shrank to 5,749 songs (#1201). On the Mac, `libfaketime` is
installed (`brew uninstall libfaketime`) and `android/.claude/` is in the primary checkout's `.git/info/exclude`.
