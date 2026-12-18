# R8 release smoke (2026-12-18)

Minified `:android:app:assembleBenchmarkRelease` (same R8 config as release, debug-signed, package
`com.simplecityapps.shuttle`) on a remote-emu lane (API 37), driven with adb and `remote-emu.sh tap-text`
(Maestro 2.14 would not attach to the lane's `localhost:` serial). Screenshots are in `build/r8-shots/` (not committed).

Verdict: no R8 problem found, no rule changed. `missing_rules.txt` was not produced and
`check-r8-jni-keeps` reported OK.

| Step | Result | Evidence (`build/r8-shots/`) |
|---|---|---|
| a. cold start, onboarding, Home | pass | `a-cold-start.png`, `a-after-permission.png` |
| b. local tags: 5 fixture mp3s show title, artist, album, duration | pass | `b-songs.png`, `b-albums.png` |
| c. play, pause, skip, background, media notification | pass: media session PLAYING/PAUSED, skip moved the item, notification posted with 6 actions (shade screenshot not captured) | `c-playing.png` |
| d. search, album, artist, new playlist | pass | `d-search.png`, `d-album.png`, `d-artist.png`, `d-playlist.png` |
| e. every Settings page, dark theme, telemetry page, Pro screen | pass: Pro screen shows "Checking your purchases with Google Play…" | `e-*.png` |
| f. Jellyfin demo | pass for sign-in and sync (5 songs); streaming blocked, see below | `f-jf-after-auth.png`, `f-library-after-sync.png` |
| f. Navidrome demo | pass for sign-in and sync (501 songs) | `f-navidrome.png` |
| f. play a streamed song | not testable: `ServerStreamDeniedException` "Streaming Jellyfin from its server isn't allowed" (Pro entitlement; a non-Play build is never Pro) | `f-stream-play.png` |
| g. Cast picker | pass: "Cast to" sheet opens | `g-cast.png` |
| h. download a streamed song | not testable, same entitlement gate | `h-download.png` |
| i. force-stop, cold start, restored queue | pass on the second launch: mini player shows the restored "Playback Five". The first launch hit a pre-focus ANR (`Waited 5001ms for FocusEvent`) while the box load average was 35 | `i-restored-3.png` |

Logcat grep (`ClassNotFoundException|NoSuchMethod|NoSuchField|SerializationException|IllegalAccess|InstantiationException|AbstractMethodError|FATAL EXCEPTION|R8$$`):
every hit was system or GMS (`R8$$SyntheticClass` frames in system_server, `gxsj.getScopes` in GMS, `lowpool` FATAL in
Google Play services), none in the app process.

## Not covered

- Streaming playback and offline download from a server: needs a Pro entitlement; test on a Play-installed build.
- Notification control taps and the shade screenshot; Cast with a real receiver.
- Release signing, Sentry and PostHog init with real keys.

## Broad rules in `proguard-rules.pro` that look unneeded

Listed only, not removed; none was tested by removal.

- `-keep class com.simplecityapps.shuttle.model.** { *; }`, `.query.**`, `.sorting.**`: the model and query classes
  live in `:android:domain`, which is plain Kotlin reached by direct calls; nothing reflects on them. Likely droppable
  unless they are persisted by name (Room entities are annotated and kept by Room's rules).
- `-keep public class * extends java.lang.Exception`: only matters if exception class names are matched at runtime;
  it also stops obfuscated Sentry exception names.
- `-keepclassmembers class com.simplecityapps.shuttle.** { *** Companion; }` and the matching `serializer(...)` rule:
  the kotlinx.serialization plugin ships its own consumer rules, and most `@Serializable` classes now live under other
  package roots (`com.simplecityapps.mediaprovider`, `.playback`), so this package-scoped pair is likely a no-op.
- `-keep,includedescriptorclasses ... **$$serializer { *; }` under `com.simplecityapps.shuttle.**`: same reason.
