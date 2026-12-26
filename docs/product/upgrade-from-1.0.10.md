# Upgrading from 1.0.10

What a user of the legacy Play build (1.0.10, commit `a3a79c54`, database schema 40) keeps when the rewrite
installs over it. Status: **kept** (unchanged), **migrated** (converted, tested), **lost by design**, **BROKEN**
(filed), **untested**. The last 1.0.x build is 2026.12.17 (`v26121701`), also schema 40.

## Library database

| Data | Status | Notes |
|---|---|---|
| Database, schema 40 → 64 | migrated | No song is removed. Not every step is additive: 45 → 46 deletes the Favorites playlists it converts, and 52 → 53 and 56 → 57 rebuild tables. `LegacyReleaseUpgradeTest` opens a 1.0.10 database through the whole chain. |
| Songs, ids, exclude flags | migrated | The first import keys songs by path and keeps their ids. 1.0.10 SAF songs (`content://` paths) are remapped to file paths by id first (`LegacySafSongsImportTest`). MediaStore, `jellyfin://item/`, `emby://item/` and `plex://` paths are unchanged. |
| Playlists | migrated | Kept with their entries. A legacy SAF song (one under a document URI of a tree that is no current include or extra folder) the remap can't match is held on every import, one started by adding another folder included, with its playlist entries, until a file matches it or the user removes or excludes its folder. One whose folder can't be told from its id stays. A document song under a current folder goes when its file does, so re-granting the very tree a legacy song's URI names makes it an ordinary song again. |
| Favourites | migrated, with gaps | A Shuttle playlist with no external id and one of 14 "Favorites" names becomes `favouritedAt` flags and is deleted (45 → 46), including one the user made themselves. |
| Favorites kept in a server playlist, or matched to a `Favorites.m3u` | untested | From code, 45 → 46 skips these: the playlist and its songs stay, but nothing gets a heart. |
| Favourites on server songs | BROKEN (#1290, #1318) | 52 → 53 queues every Jellyfin, Emby and Plex heart, and they are sent from the first launch. From code, a heart sent while the launch import runs can be cleared until a later sync, and Plex ratings become 5 stars. |
| Play counts, last played | kept | Columns on the song row, which keeps its id. |
| Play history (`play_events`) | migrated (#1023, fixed) | Seeded from `lastCompleted` (48 → 49) with the legacy path; `remapPaths` now rewrites `play_events` and resume points in the same transaction (`SongPathRemapHistoryTest`). |
| Resume points | migrated (#1023, fixed) | Same remap. |
| Saved queue | migrated | Restored by song id, which survives the import; a malformed entry is skipped rather than failing the restore (`SavedQueueTest`). |
| Remote (Jellyfin/Emby/Plex) reimport over legacy rows | tested (`LegacyRemoteLibraryImportTest`: favourites, playlist entries, unlisted rows, saved queue; a duplicate row for one server item can't exist, `index_songs_path` is unique) | |
| Real `TaglibMediaProvider` remap, music permission declined | tested (`LegacySafSongsRealProviderImportTest`; #1025 stays open for the remaining gaps) | |

## Settings

| Data | Status | Notes |
|---|---|---|
| Preferences file, keys and types | kept | Same default prefs file and `encrypted_preferences`; reads tolerate a wrong type (`Setting.kt`). |
| Server credentials | kept | Same keys (`ServerCredentialStoreTest`). |
| Queue, EQ, replay gain, theme, tabs, sort orders | kept | `SettingsRepositoriesTest`, `GeneralPreferenceManagerTest`, `PlaybackPreferenceManagerTest`. |
| Widget dark mode, ignore playlist duplicates, trial dialog flag | lost by design | |
| Rating dialog date | kept | Same key, `last_viewed_rating_flow`. |
| Rescan "Never" | lost by design | Becomes Daily (#771). |
| First-run setup | kept | Android has no onboarding (#379); the source setup flow is iOS-only. A 1.0.10 SAF user is asked for the music permission once on first launch. |

## Pro entitlement

| Legacy SKU | Status | Notes |
|---|---|---|
| `s2_iap_full_version`, `s2_iap_full_version_low` | migrated | Pro (legacy lifetime). |
| `s2_subscription_full_version_monthly`, `_yearly`, `_yearly_low` | migrated | Pro while the subscription is active. |
| All of the above, first launch before Play answers | migrated (#1024, fixed) | Pro is seeded once from 1.0.10's `app_purchased_date` until Play answers; Play's first answer replaces it. |
| A PENDING legacy purchase | lost by design (#1024) | 1.0.10 counted it as paid; the rewrite waits for PURCHASED. |
| 1.0.10 trial state | lost by design | Ignored (`EntitlementRepository`). |

Mapping covered by `EntitlementResolverTest` and `PurchaseEntitlementTest`; device restores are #940.

## Analytics and crash reporting

Firebase is replaced by Sentry and PostHog (#481); see `docs/release/play-declarations.md`. `pref_crash_reporting` and `pref_firebase_analytics` keep
their keys but now default to on (1.0.10 defaulted off). A 1.0.10 user who toggled either keeps that choice; one who
never did gets both on, and `InstallDefaults` shows the one-time "analytics is now on" notice on the first launch
after the upgrade.

## Device check for Tim

1. On a spare Android device, install 1.0.10 from Play (uninstall any dev build first; the release build has the same
   application id).
2. In 1.0.10: add music via a SAF folder (Shuttle provider) and, if you can, a Jellyfin server. Play a few songs to
   the end, favourite two, make a playlist, exclude one song, change the theme, EQ and a sort order. Leave the queue
   mid-song. If you own a legacy SKU on that account, check Pro shows.
   Also favourite a Plex track you have rated, and keep one playlist called Favorites on a server or as an m3u file.
3. Sideload the rewrite's release build over it (`adb install -r`), first launch online.
4. Verify: library, playlists, exclude flag and play counts are all there; Favorites holds both songs
   (device-checks.md "Favorites" section); settings kept; the queue restores; Pro still shows; the analytics notice
   appears once. Check the Plex track's rating on the server, and count the hearts on server songs before and after the
   first sync.
5. History: Home's history-based shelves (Heavy Rotation, Rediscover) count the songs played in step 2, SAF songs
   included (#1023).
6. Repeat 1–3 with Play unreachable at first launch but the server reachable (Wi-Fi with no internet, server on the
   LAN): Pro shows and streaming from the server works from the seeded entitlement (#1024).
7. Legacy SKU restores: device-checks.md, "legacy SKU" items (#940).
