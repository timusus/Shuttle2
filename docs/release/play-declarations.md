# Play declarations (data safety, foreground services, permissions)

Answers for the Play Console forms, from the release manifest sources and the telemetry code on main. 1.0.x
(`2c586573c`) used Firebase with collection switched off in the manifest; the rewrite replaces it with Sentry and
PostHog. Re-check this file whenever a permission, service or SDK changes.

## Data sent off device

| SDK / endpoint | What it sends | Consent |
|---|---|---|
| Sentry (`SentryCrashReporting`) | Crashes, ANRs, session starts; stack traces, device model, OS version, app release, breadcrumbs. Messages and breadcrumbs pass `TelemetryScrubber` (URLs, credentials, emails, IPs, hosts, paths removed). `sendDefaultPii = false`, no user id, no tracing, no profiling. Sentry sees the request IP as the connection source. | Setting `pref_crash_reporting`, **default on**, Settings > Privacy. Turning it off closes the SDK. |
| PostHog, EU host (`PostHogAnalytics`) | Anonymous events: `Application Opened/Installed/Updated/Backgrounded`, `paywall_*`, `purchase_*`, `trial_started`, `server_connected`, `crossfade_skipped`, `onboarding_completed`, `entitlement_resolved`, `podcasts_promo_*`; properties `app_version`, `app_version_code`, `build_type`, the SDK's device/OS fields, and a PostHog-generated anonymous id. No `identify`, no screen views, no session replay. | Setting `pref_firebase_analytics`, **default on**, Settings > Privacy. Not initialised until the stored choice is on. |
| Google Play Billing | Purchase and subscription state, handled entirely by Google Play. | Required for Pro. |
| Google Cast (Play Services) | Discovers Cast devices on the LAN; the app sends the stream URL to the chosen device. | User starts casting. |
| Jellyfin / Emby / Plex / Subsonic servers | Credentials and library requests to the server the user adds. Plex also calls plex.tv for sign-in and server discovery. | User-added. |
| LRCLIB (`lrclib.net`) | Artist, title, album, duration for lyrics lookup. | `pref_fetch_lyrics_online`, **default off**. |
| Last.fm, ListenBrainz | Scrobbles (track metadata, timestamps) and the account token. | Only after the user signs in. |

No Firebase, no advertising id, no location, no contacts, no S2 API of ours, no data sold. Traffic is HTTPS except where
the user points a media server at an `http://` address: the network security config permits cleartext (LAN servers).
Analytics and crash data are deleted on request to the developer (PostHog and Sentry projects); there is no account.

## Data safety form, in the form's order

**Does the app collect or share user data?** Yes.
**Is all data encrypted in transit?** Yes for the data the app collects and sends to us (Sentry, PostHog: HTTPS). Media
servers the user configures can be cleartext, but that is the user's own server, not collected by us; answer Yes.
**Can users request deletion?** Yes, by contacting the developer (link the privacy policy, `shuttlemusicplayer.com/privacy`).

| Category > type | Collected | Shared | Purpose | Optional? |
|---|---|---|---|---|
| App info and performance > Crash logs | Yes (Sentry) | Yes, to Sentry as a service provider; Play treats a processor acting on our behalf as not "shared", so answer **not shared** | App functionality / Analytics | Optional (user can turn off) |
| App info and performance > Diagnostics | Yes (ANRs, session data, device and OS info) | Not shared | Analytics | Optional |
| App activity > App interactions | Yes (PostHog events above) | Not shared | Analytics | Optional |
| Device or other IDs > Device or other IDs | Yes (PostHog anonymous id; not the advertising id) | Not shared | Analytics | Optional |
| Financial info > Purchase history | Not collected by us; Google Play handles it | n/a | n/a | n/a |
| Location, contacts, photos, audio files, personal info | No | | | |

Audio files are read on device and not uploaded. Mark "Data processed ephemerally": no.
"Users can choose whether data is collected": yes (both toggles).

## Foreground services

Permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `FOREGROUND_SERVICE_DATA_SYNC`.

**mediaPlayback** (`PlaybackService`, Media3 session service)
- Justification: "Shuttle Music is a music player. Playback must continue when the user leaves the app or turns the screen off, with notification, lock-screen and headset controls. The service holds the Media3 session that drives them."
- Demo video: start a song, press Home, show the media notification, pause and skip from it, lock the screen and resume from the lock screen.

**dataSync** (two uses, one declaration)
- `SongDownloadService` (Media3 `DownloadService`): user-requested offline copies of songs from their own media server.
- `SystemForegroundService` (WorkManager) running `MediaImportWorker`: library sync from the user's sources.
- Justification: "Users download songs from their own Jellyfin, Emby, Plex or Subsonic server for offline listening, and the app syncs their library. Both are user-initiated transfers that must finish when the app is not in the foreground; a progress notification is shown throughout and the user can cancel."
- Demo video: connect a server, choose Download on an album, press Home, show the progress notification, return and show the songs available offline; then start a library rescan and show its notification.

## Permissions

| Permission | Why | Play declaration |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Streaming, downloads (Wi-Fi only option), Cast | none |
| `ACCESS_LOCAL_NETWORK` | LAN media servers and Cast on Android 17 | none |
| `READ_MEDIA_AUDIO`; `READ_EXTERNAL_STORAGE` (max SDK 32) | Scan the user's music | Audio only; no `READ_MEDIA_IMAGES/VIDEO` |
| `WRITE_EXTERNAL_STORAGE` (max SDK 28) | Delete a song file on Android 9 and below | none |
| `POST_NOTIFICATIONS` | Download and playback notifications | none |
| `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS` | ExoPlayer; bit-perfect USB output | none |
| `FOREGROUND_SERVICE*` | above | FGS declarations above |

## Differences from 1.0.x

- 1.0.x declared Firebase Analytics and Crashlytics but shipped with collection **off** in the manifest and defaulted off; the rewrite collects crash and analytics data, **defaulting on** (opt-out, with a one-time notice: `welcome_telemetry` for new installs, a home snackbar for upgraders). The data safety form must change from "no data collected" to the table above.
- New permissions: `POST_NOTIFICATIONS`, `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS`, `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `ACCESS_LOCAL_NETWORK`, `WRITE_EXTERNAL_STORAGE` (max 28), and the three foreground-service permissions.
- Foreground services: `dataSync` is new. 1.0.x's app manifest had no foreground-service permission; check the Console for what 1.0.x declared for `mediaPlayback` (its playback module's manifest was not audited).
- Default-on collection is a product decision (#481, closed). Play accepts it if the privacy policy and data safety form say so and the toggles work; make sure `shuttlemusicplayer.com/privacy` names Sentry and PostHog.
