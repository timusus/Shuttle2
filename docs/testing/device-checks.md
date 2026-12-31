# Device checks

Checks that need a real device, real audio, or a real Cast/Jellyfin setup, and that the emulator
checks (`support/scripts/checks/run-all.sh`) can't cover. Work through them on a debug or internal
build, tick them off, and file anything wrong with `/note`. Remove ticked items once a release ships.

iOS checks are in [device-checks-ios.md](device-checks-ios.md).

## Playback refactor (#250), S0–S7 and the callbacks → flows work

### Service and notification
- [ ] Resume playback from the notification after the service has stopped.
- [ ] RS-53: disconnect Bluetooth while playing. Playback pauses.

### Next-track preparation and slow loads (#300)
- [ ] A slow Jellyfin transcode or Cast load (weak Wi-Fi, large FLAC) that takes more than 30 s still plays that track instead of skipping it.

### Next-track ownership (#315)
- [ ] Jellyfin: let an album play through; every transition is gapless, and ReplayGain is right on each track.
- [ ] On a slow server, skip and then immediately reorder the queue: the track that plays next is the new next song, not the old one.

### Widgets (after the WidgetManager migration)
- [ ] On the launcher, the widget updates on skip, pause and resume, and shows the artwork.
- [ ] The widget controls work while the app is in the background and after a force-stop.

### Tag edits reaching a queued song (#270)
- [ ] After that edit, the queue sheet and mini player show the new title too.

### Audio (still outstanding from earlier stages)
- [ ] ReplayGain sounds right by ear (final listening pass).
- [ ] Gapless joins with the EQ on have no click (#365; its test is ignored until fixed), and a real FLAC album plays gapless by ear.
- [ ] The EQ survives a Cast round-trip.
- [ ] A real 24-bit FLAC plays cleanly (FLAC decoding is native, device-only).
- [ ] Plex streaming (#362): from the first song of "S2 Transcode Test", one skip lands on the WMA track, which plays (transcoded), as do the ALAC and AIFF ones; pause, force-stop and reopen, and the queue restores on the same song and position. — automated: `emu-verify.sh --remote plex --check remote-playback`

## Ported PRs (Sep 2026)

### USB DAC direct output (#198), Android 14+ with a USB DAC
- [ ] Turn on Settings → Playback → USB DAC direct output, plug in the DAC, play a 44.1 kHz and then a 48 kHz file. Both play at the right pitch and speed, with no glitch at the track change.
- [ ] With it on, the equaliser and ReplayGain have no audible effect; turn it off and they apply again.
- [ ] Toggle it while paused, then resume. Output switches without a restart of the track.
- [ ] Unplug the DAC mid-track. Playback continues (or pauses) on the phone speaker with no crash; replug and it goes direct again.

### Open audio files from other apps (#186)
- [ ] A FLAC by content:// URI, and a real messaging-app attachment (a FileProvider URI with a read grant), each play in S2.
- [ ] After opening a file, force-stop and reopen S2. The queue restores without errors, and the opened file is skipped with a message if it can no longer be read.

### M3U playlist sync (#168), needs a real SAF folder
- [ ] Add a folder holding an .m3u as an S2 Media Provider on a fresh install (#371, #127). The playlist appears after that first scan, with no rescan. Then edit the .m3u on disk (swap a song) and rescan (#116): the playlist holds exactly the file's songs in its order, and the file itself is unchanged by the rescan.
- [ ] No folder granted (#415): put an .m3u in Download or Music (songs it names relative to its own folder, e.g. `../Music/a.mp3`) and rescan. The playlist appears. Then grant the folder holding it: still one playlist after the rescan, not two. Try it on Android 13+ with only the audio permission: if the playlist doesn't appear, READ_MEDIA_AUDIO doesn't expose .m3u files on that build (no extra permission is requested for it), so note the Android version here. Before granting, add a song to the playlist in S2 and rescan: the song stays (S2 can't write the file, so it keeps its own edits and only adds songs new in the file; a song removed in S2 that the file still lists comes back). After granting and rescanning, it's still one playlist with that song, and the file now lists it too. A playlist in an excluded folder isn't imported, nor is an HLS `.m3u8` (a video or radio stream index).

### Playback reporting (#191)
- [ ] Play a Jellyfin song, then an Emby song, in one session. The Jellyfin dashboard clears it when S2 moves to Emby, and each dashboard clears it on stop.

## Cast through Media3's Cast player (#345)

The Cast player now plays the queue on the receiver itself: a window of up to 100 items around the current one, in
play order. Coming back to the phone always lands paused, at the receiver's position.

- [ ] Cast a local file while playing. It carries on on the receiver from the same position, with title, artist, album and artwork showing.
- [ ] While paused, switch to Cast. It stays paused on the receiver at the same position.
- [ ] Cast a Jellyfin song (then an Emby and a Plex one). It plays on the receiver, seeks, and moves on to the next song.
- [ ] Cast a Jellyfin song the receiver can't play as it is (an ALAC or high-bitrate FLAC file), then the same with transcoding forced (a low streaming bitrate), then an Emby one. Each plays, from the phone's position, seeks, and moves on to the next song (RS-38). With a long Jellyfin queue, casting starts within a few seconds and the next songs keep arriving.
- [ ] Turn shuffle on while casting, then skip a few times. The receiver plays the songs S2's queue shows as next, in that order; turning shuffle off goes back to queue order.
- [ ] Cast a queue of 1,000+ songs from the middle. It starts playing within a few seconds; skip forward past 90 songs and back; the receiver keeps up, and skipping back 10 still works.
- [ ] Add, remove and move songs in the queue while casting. The receiver's next songs follow; the song playing carries on (a brief restart of it is known).
- [ ] Mid-track, switch local → Cast, then Cast → local. Each lands on the same song within a second or two of the position; on the phone it's paused.
- [ ] Skip to the next track and switch to Cast at once. The new track starts at 0:00 on the receiver.
- [ ] Toggle local → Cast → local quickly. It ends up paused on the phone at the right position, with no double audio.
- [ ] Let a song end on the receiver. The next one plays, and S2's now playing, notification and lock screen follow it.
- [ ] While casting, the notification and lock screen controls (play, pause, skip, seek) control the receiver, and there's only one S2 media notification.
- [ ] Disconnect by turning the receiver off or leaving Wi-Fi mid-track. The phone comes back paused at about the last position, and force-stopping and reopening S2 resumes there.
- [ ] With a system EQ app attached, switch to Cast. The EQ app detaches; switch back and it reattaches (RS-21 below).
- [ ] Duck (e.g. a navigation prompt) while local, then switch to Cast and back. Volume is normal and nothing is stuck ducked.
- [ ] Force-stop S2 while casting, reopen it, and reconnect. Playback on the receiver picks up S2's queue (it reloads the current song).
- [ ] Cast a local song, then a Jellyfin one, and each time kill S2's process without ending the session (`adb shell am kill com.simplecityapps.shuttle.dev` with S2 in the background, not force-stop). Reopen S2 (#353). The receiver carries on with no skip, S2 shows the song it's playing at about its position, `adb logcat` shows no 403 from S2's server, and the artwork loads. Skip forward and back: both play.
- [ ] While casting a Jellyfin song, from a laptop on the same Wi-Fi, `curl -i http://<phone-ip>:5000/songs/<id>/audio` and the same with a made-up first path segment. Both answer 403 with no `Location` header (RS-37). The receiver's own URL (from `adb logcat` or the receiver's debug console) carries a 32-character key and plays; after disconnecting and casting again, the old URL answers 403.
- [ ] Cast the last two songs of a queue with repeat off and let them play out. The receiver stops after the last, S2 shows it paused on that song, and the play count of both goes up (RS-39). Stop the receiver from the Google Home app mid-song instead: S2 doesn't count it as played.
- [ ] With repeat-all on, cast a queue of 150+ songs from about 5 from the end and let it play past the last song (or skip there). The receiver goes on to the first song of the queue without stopping, and S2 shows it; do the same with a 3-song queue (RS-40).

## Media session through Media3 (#345)

The media session, notification and Android Auto browsing now go through Media3's session library. The
notification is Media3's own, with shuffle and repeat as its extra buttons.

- [ ] Android Auto (DHU): browse Artists, Albums, Playlists and a song list; play a song. Its album plays from that song, and the queue view lists the queue and skips to a chosen item (RS-42, RS-43).
- [ ] Android Auto (DHU): Shuffle All plays, and search ("play <song>") finds and plays the song.
- [ ] Android Auto (DHU), on a phone where Android Auto came from Play rather than with the system: the root lists Artists, Albums, Playlists and Shuffle All, not an empty list, so Auto is still trusted by its package name now that the signature check is gone (RS-47). Ask Google Assistant on the phone to "play <song> on Shuttle Music": it plays.
- [ ] Lock screen: title, artist and artwork show; play, pause, skip and seek work; the shuffle and repeat buttons change the modes and their icons follow (RS-45).
- [ ] Notification: the same controls work, the artwork shows, and there's only one S2 media notification. Paused, it can be swiped away.
- [ ] Bluetooth headset: play/pause, next and previous (single, double and triple press) act on S2.
- [ ] Resumption after reboot: after a reboot, the system's media resumption controls (quick settings) show the last song; play resumes the saved queue at that song (RS-44). The same with a headset's play button.
- [ ] Assistant, spoken (#424): "play <artist> on S2", "play the album <album> on S2", "play <song> by <artist> on S2", "play the playlist <playlist> on S2", "play some <genre> on S2" and "play music on S2" each play the right thing (RS-60, RS-61), with S2 force-stopped (RS-62) and with it open. Try the name the launcher shows too ("on Shuttle"), and note which names Assistant picks S2 for; the intent itself is automated by `checks/voice-search.sh`.
- [ ] A 10,000-song queue: the notification and lock screen stay responsive when the queue changes.

## Android 17 background-audio hardening (#571), needs an API 37 image and targetSdk 37

At targetSdk 37, playback, audio focus requests and volume changes from the background fail unless a foreground service with while-in-use capability (`mediaPlayback`) is running. Run these on an API 37 emulator or device once targetSdk is bumped (#527 slice 5); until then, force the hardening on with `adb shell cmd audio set-enable-hardening throw` (or `enable`/`disable`) and read its state with `adb shell dumpsys audio | grep -i AudioHardening` (`partial` = no foreground service, `full` = foreground service without while-in-use). Throughout, the expected result is audio playing audibly with no AudioHardening suppression in `dumpsys audio`.

- [ ] Play, press Home, wait for the notification to settle, then play/pause and skip from the notification and the lock screen: playback follows each command.
- [ ] Widget buttons (play/pause, next, previous, shuffle, repeat) with the app swiped away and no notification showing: each starts playback or does its action, with no crash.
- [ ] Launcher shortcuts (toggle playback, shuffle all) and a voice search ("play <artist>"), app not running — both start from a NoDisplay or transparent activity, so whether that counts as visible is the question: audio plays and the notification appears.
- [ ] Headset or Bluetooth play button, or the system's resumption controls (quick settings), after a reboot with no app running: the saved queue resumes audibly.
- [ ] Android Auto (or the Desktop Head Unit), app not running: browsing and tapping a song plays it.
- [ ] Call during playback, hang up, with the app in the background: playback resumes if it was playing, with the notification back.
- [ ] Press play during a call, then hang up: audio starts audibly after hang-up, with the notification showing. Both orders: pressed in the app then backgrounded for over a minute — the service stays in the foreground from the press until the held play starts (`ForegroundHold`); `dumpsys activity services com.simplecityapps.shuttle.dev` shows it foreground throughout the call — and pressed from the notification while already backgrounded, where the hold may lack while-in-use capability.
- [ ] Press play during a call, then pause or change the queue in the app before hanging up: no "Loading" notification is left showing, and nothing plays after hang-up.
- [ ] Pause for longer than the notification lingers (the service leaves the foreground, 10 minutes by default), then play from a Bluetooth device or Android Auto (DHU) while the app is in the background: audio plays, never a crash.
- [ ] Sleep timer ending and a Cast handover with the screen off: no crash and no stuck notification.

## Audio focus (#345 step 3)

ExoPlayer handles audio focus now, in place of S2's own helper, and keeps focus while paused; `CallHold` holds
a play during a call. Rules in `docs/testing/playback-behaviour-spec.md`.

- [ ] RS-50: while playing, take a phone call and pause S2 from its notification during the call. End the call: S2 stays paused.
- [ ] RS-55: while playing, hold the home button for the voice assistant, and press play in S2's notification while it listens. S2 takes focus back and plays at once.
- [ ] RS-51: with navigation (Google Maps) giving spoken directions, S2's volume drops during each prompt and comes back after it, without pausing.
- [ ] RS-52: while playing, start another music app (e.g. YouTube Music). S2 pauses and stays paused after the other app stops.
- [ ] RS-04: pause S2, then start another music app. It plays normally; stop it, and S2 stays paused.
- [ ] RS-04: pause S2, then let a navigation prompt or a notification sound play. S2 stays paused afterwards.
- [ ] RS-54 (Android 12+): with S2 paused, take a phone call and press play in S2 (app, notification, and a headset button). Nothing plays over the call, and S2 shows paused; end the call and S2 starts playing.
- [ ] RS-54 (Android 11 or lower): with S2 paused, take a phone call and press play in S2. Nothing plays over the call, and S2 stays paused after it; press play again to start.
- [ ] RS-54: with S2 paused, start a WhatsApp or Meet call and press play in S2. Same as a phone call.
- [ ] Cast: duck while casting (a navigation prompt), then switch back to the phone. Local playback is at full volume.

## Behaviour spec, device-only rules

The rules in `docs/testing/playback-behaviour-spec.md` the JVM can't run.

- [ ] RS-17: with the EQ on (any non-flat preset) and ReplayGain on, a 24-bit FLAC plays to its end cleanly, with no noise or skip. (The 24-bit PCM path is covered by `AudioOutputSpecTest`; this row is for native FLAC decoding.)
- [ ] RS-18: with a system EQ app (e.g. Wavelet) attached, change a setting that rebuilds the player (turn USB DAC direct output on and off) and skip. The EQ app keeps applying.
- [ ] RS-19: play a song from the "S2 Transcode Test" album on Jellyfin and then Emby with transcoding forced (a low streaming bitrate). Each plays, seeks, and advances to the next song.
- [ ] RS-20: with USB DAC direct output on, seek to the last second of a track and change the output format (turn the setting off and on) just as it ends. The next track plays from its start, with no skip past it.
- [ ] RS-21: while paused on Cast, seek from another sender (e.g. the Google Home app). S2's seekbar moves to the new position.
- [ ] RS-21: on Cast, press Previous before the receiver has reported a position (straight after a skip). The song restarts rather than jumping two songs back.
- [ ] RS-21: with a system EQ app attached, switch to Cast. The EQ app detaches; switch back and it reattaches.

## Local scanner through MediaStore (#370)

The S2 (TagLib) provider now finds files with a MediaStore query and reads them through content URIs. The emulators cover only API 36 and 37.

- [ ] With an SD card holding music, select only the S2 provider and import. Songs from the card show up with full tags and artwork, and they play.
- [ ] On an API 29 device, import with only the S2 provider. Every song imports with the same tags as the MediaStore provider shows, and they play.
- [ ] On an API 24–28 device, the same check as on API 29.
- [ ] On a real 10k-track library, time a full import with the S2 provider (`Import complete in` in logcat) and compare it with the last Play build, which walks SAF folders.

## Devices without Google Play (#167)

- [ ] On a device or profile without Google Play services and the Play Store (GrapheneOS without sandboxed Play, or an AOSP emulator image), install S2 and play a local song. It launches without crashing, Now Playing shows no Cast button, and the S2 Pro screen says prices are unavailable.

## Default music app (#106)

- [ ] S2 is offered wherever the device picks a music app (the OEM default music app setting, e.g. OnePlus; a Bluetooth autoplay app such as Bluetooth Autoplay Music), and "Hey Google, play <artist> on S2" plays that artist.

## Tags read from the file by the MediaStore provider (#367, #150)

- [ ] Select only the Android Media Store provider, `seed-test-media.sh gapless` and import. The two `.mka` songs show album "Gapless Album", artist "Gapless Artist" and their track numbers, not the folder name; their titles stay the file names until KTagLib returns the Matroska segment title.
- [ ] With the Media Store provider, import the #150 repro mp3 (`repro_song.zip` on the issue). Its title reads "Chanson d’un jour d’hiver", not "Chanson dâ€™un jour dâ€™hiver".

## Analytics default-on and the one-time notice (#421, #481)

- [ ] Fresh install: Analytics and Crash reporting in Settings > Privacy are already on, and Home never shows the analytics notice.
- [ ] Simulate an upgrade from a user who never chose (clear the app's data, downgrade `previousVersionCode`, or use an old build's data if you have one) with a library loaded: Analytics and Crash reporting turn on, and Home shows the one-time "S2 now shares anonymous usage data..." message once, with a Settings action that opens Settings > Privacy. Reopening Home doesn't show it again.
- [ ] Simulate the same upgrade for a user who had answered or dismissed the old consent card (no longer present) without an explicit choice: Analytics stays off, and Home never shows the notice.

## Sources parity (#474, #479)

- [ ] Force a scan to fail (turn off Wi-Fi mid-scan, or point a server sign-in at an unreachable host) and confirm Sources shows "Scan failed" with the error, and tapping it retries (#474).
- [ ] Revoke a folder's access in Settings > Apps > S2 > Permissions > Files and media (or via `adb shell content revoke_persistable_uri_permission`), confirm Sources flags it with "Access removed", and that re-picking the same folder or removing it clears the flag (#479).

## Song info sheet on phones (#463)

`ModalBottomSheet` is a separate window, so the JVM tests prove the scene and the pop, not the window's insets or gestures.

- [ ] On a phone in portrait with gesture navigation, open a song's menu → Song Info. It opens as a sheet over the screen, above the mini player and nav bar; the drag handle clears the status bar when the sheet is dragged to full height, and the last row scrolls clear of the gesture bar. Repeat with three-button navigation.
- [ ] With the sheet open, start a predictive back swipe: the sheet shrinks and follows the gesture, and cancelling it restores the sheet. Completing it dismisses only the sheet: the screen underneath and the mini player stay as they were. Swiping the sheet down and tapping the scrim dismiss it the same way.
- [ ] Open Song Info from Now Playing's More options. The player settles to the mini player first, then the sheet opens; back closes the sheet and leaves the player at Mini.
- [ ] Rotate to landscape with the sheet open (width 600 dp and up): song info shows as a screen rather than a sheet, and rotating back shows the sheet again.

## Redesign parity, device-only (#377, #382)

These are the parity items a JVM test can't prove; what's left for a device.

- [ ] Turn Settings → Appearance → Show Home on launch off, swipe S2 away and reopen it. It opens on Library, and back from Home returns to Library; with the setting on it opens on Home.
- [ ] Now Playing's Cast button finds a Chromecast on the network and connects; playback moves to the receiver.
- [ ] Turn on Settings → Playback → Keep shuffle mode, turn shuffle on, then play a different album. The new queue starts shuffled; with the setting off it starts in order.
- [ ] With Artwork → Wi-Fi only on and Wi-Fi off, a song without cached artwork shows its placeholder; on Wi-Fi it loads. With Local only on, remote artwork never loads.
- [ ] With Media session artwork on, the notification, lock screen and a Bluetooth head unit show the cover; with it off they don't.
- [ ] Add both widget sizes to the home screen, then play, pause and skip. Both update their title, artwork and play state.
- [ ] Crash reporting: with it on, force a crash on a debug build, reopen the app, and the report reaches Sentry; with it off, nothing does. With usage analytics on, events reach PostHog; with it off, none do.
- [ ] Remote Config: change a flag in the console, reopen the app (decision 6: fetch on launch, `MainActivity`), and the new value applies.
- [ ] Set S2 as the default music app, then open an audio file from Files and from a messaging app. S2 plays it.
- [ ] Long-press the launcher icon and tap the Toggle playback shortcut. Playback starts, and a second tap pauses.
- [ ] On an Android Auto head unit (or the DHU), browse the library and play a song; the transport controls work.
- [ ] Grant music access through the in-context prompt on API 32 (`READ_EXTERNAL_STORAGE` dialog) and on API 33+ (`READ_MEDIA_AUDIO`); deny it twice and the Library offers to open the app settings instead.
- [ ] Edit a Jellyfin, Emby and Plex server's address and user from Sources. The change saves and the library reimports (View-based dialogs until #434).
- [ ] Now Playing → More options → Save Queue to Playlist → New Playlist, name it and tap Create (#472). The new playlist holds the queue's songs in queue order; picking an existing playlist instead appends them.
- [ ] `support/scripts/emu-verify.sh --suite` passes with every flow green in `build/maestro/results.md`.

## Streaming quality (#504)

Set Settings → Sources → Streaming & downloads → On mobile data to 128 kbps and leave On Wi-Fi at Original. The S2 Transcode Test album on each server has a FLAC to try.

- [ ] Jellyfin: on Wi-Fi a FLAC plays as the original (the server's dashboard shows Direct Play). On mobile data the next song transcodes (the dashboard shows Transcode at about 128 kbps) and sounds right; seeking forward and back while it transcodes lands at the right position and keeps playing. A song already under 128 kbps direct-plays.
- [ ] Emby: the same as Jellyfin. On mobile data the dashboard shows the stream transcoding at about 128 kbps (the parameter is untested against Emby), and seeking while it transcodes works.
- [ ] Plex: on Wi-Fi a FLAC plays as the original file. On mobile data the next song plays through Plex's transcoder (Plex Web → Dashboard shows a transcode at about 128 kbps); seeking while it transcodes lands at the right position, and a song whose bitrate is already under the cap plays the original. Server side verified against the Plex test server, 2026-10-05: the transcode session is stopped by `/video/:/transcode/universal/stop` and a seek (same session id, new `offset`) replaces it at the new position; the capped transcode's bitrate is not checked (the test tracks are synthetic, so the VBR output sits far below 128 kbps). Plex also answers 400 to a second, different session id for the same track (`support/scripts/plex-transcode-probe.sh`).

## Transcode format and download quality (#893, #766)

Set On mobile data to 128 kbps and use mobile data (or a metered hotspot). The S2 Transcode Test album on each server has a FLAC to try.

- [ ] Transcode format Opus, Android: Jellyfin and Emby play the FLAC as an Opus HLS transcode in fMP4 segments (unverified against either server: the dashboard should show Opus), and seeking works. Plex falls back to AAC, Subsonic to MP3.
- [ ] Transcode format MP3, Android: Jellyfin, Emby and Plex play an MP3 HLS transcode (MPEG-TS segments) and seek; on Plex this is the first use of MP3 in its HLS profile.
- [ ] Download quality 192 kbps: downloading the FLAC from each server saves a 192 kbps file in the chosen format (MP3 on Plex) that plays offline; a song already under 192 kbps downloads as the original.

## Crossfade clipping and the equalizer preamp (#544, #545, #236)

Crossfade is not user-enabled yet; turn it on with a debug build's crossfade setting (or leave it for when it ships). Test with a local album and a Jellyfin album.

- [ ] Crossfade off: local and server albums play gaplessly end to end, seeking works, and renaming a playing song's tag updates the title without a skip or glitch.
- [ ] Crossfade on (e.g. 6 s): consecutive local songs overlap and fade smoothly; a transcoded server song (mobile-data quality 128 kbps) whose tail can't be decoded plays to its real end instead of cutting off early.
- [ ] Crossfade on (#561, #562): the notification, lock screen and Android Auto show each song's full length, which doesn't change a few seconds into the song; the next Jellyfin song starts crossfading without a buffering pause.
- [ ] Crossfade on (#569): start casting mid-song; the receiver plays each song whole (no early cut), and coming back crossfades locally again. PostHog shows a `crossfade_skipped` event with `reason` `cast` as the receiver moves on, and `unseekable` or `tail_late` for a transcoded server song that plays whole.
- [ ] Equalizer: Bass boost with the preamp at 0 dB is quieter than EQ off, as expected; raising the preamp brings the level back, and at +12 dB with a loud track it clips cleanly (no crackle or wrap-around noise).

## Jellyfin Quick Connect (#505)

- [ ] In the Jellyfin sign-in dialog, tap Use Quick Connect. S2 shows a code; open a browser to the same server's web client, sign in, and enter the code under Quick Connect. S2 signs in without ever asking for a password.
- [ ] Start Quick Connect, then close the dialog before approving. Reopening it and starting again works cleanly (no stuck poll from the first attempt).
- [ ] Start Quick Connect and let it sit unapproved for the full ten minutes: it reports the code expired.

## Favourites as a song flag (#528, #497)

- [ ] Upgrade from the Play build with a few songs in Favorites (and a Favoriten playlist made under German, if you have one): after the upgrade, Library → Playlists shows one Favorites smart playlist first, holding all of them, newest favourite first, and no old Favorites playlist.
- [ ] Change the app's language (e.g. to German and back): there is still exactly one Favorites list, and the heart in Now Playing still shows the same songs as favourites.
- [ ] Heart a song in Now Playing, add an album to Favorites from its menu, and remove a song from Favorites in its menu inside the Favorites list; each shows up (or leaves) straight away, and the removal's Undo brings it back.
- [ ] Android Auto: Playlists lists Favorites first, and playing a song from it plays the list from that song.

## Settings and Equalizer ViewModels in shared code (#586 wave 3)

- [ ] Equalizer: turn it on, pick a preset (including Vocal reduce) and move the preamp; kill and relaunch the app; all three are kept and still audibly apply.
- [ ] Settings: the ReplayGain toggle still changes playback loudness between tracks.
- [ ] Settings: copying and sharing the logs still works, and the last-scan date shows the same as before.

## System shortcuts and session actions (#761)
- [ ] Notification: shuffle and repeat buttons show with the current state; tapping each changes the mode and the icon follows.
- [ ] Lock screen: the media controls offer shuffle and repeat, and tapping them works with the screen locked.
- [ ] Android Auto: shuffle and repeat appear on the now-playing screen and toggle.
- [ ] Long-press the launcher icon: Play/Pause, Shuffle all and Search are listed.
- [ ] Shuffle all (app closed): starts playing the whole library shuffled, and shuffle shows as on.
- [ ] Search (app closed and app open on another tab): opens the Search tab.

## Output switcher (#760)
- [ ] Phone with Play services and no Cast targets nearby: the Cast button on Now Playing opens Android's output switcher listing Bluetooth and wired outputs; picking one moves playback.
- [ ] Android 13 or lower (API 33 and below): the Cast button opens the Cast device chooser and still works; Bluetooth outputs are switched from the system panel.
- [ ] Device without Google Play services (or Cast unavailable): Now Playing shows an Audio output button instead of Cast; tapping it opens the system output switcher.

## Casting device name (#795)
- [ ] Phone with a Cast device nearby: start a song, then cast to the device from Now Playing's Cast button. The mini player's second line and Now Playing (under the artist) both read "Playing on" and the device's name, with the Cast icon; stop casting and the mini player shows the artist again, Now Playing the quality line.

## Shell chrome in landscape (#799)
- [ ] Phone with a display cutout, held in landscape with the cutout on the left, then on the right: the mini player's artwork and controls, and the full player's content, clear the cutout while their background still runs to the screen edge. Open Settings (the rail slides away) and check the mini player and full player again.
- [ ] Phone in portrait: open Settings and press back. As the bottom bar slides away and back, the page's bottom edge moves with the mini player, with no jump and no gap or overlap at the end.
- [ ] Phone in landscape (rail): open Settings and press back. As the rail slides out and in, the page's left edge moves with it, never jumping past the cutout.

## Settings in library backups (#769)
- [ ] Settings, Library, Back up library: save the file. Then change several settings (theme and accent, pure black, crossfade, replay gain mode, equalizer on, which tabs show, rescan frequency, minimum track length).
- [ ] Settings, Library, Restore library backup: a dialog says your settings will be replaced; Cancel does nothing, Choose file opens the picker. Pick the saved file: every setting you changed comes back, the theme changes straight away without restarting, and the Library, Playback and Appearance screens show the restored values.
- [ ] After the restore you are still signed in to any Jellyfin, Emby or Plex server, and the music folders you had added are unchanged.
- [ ] Restore a backup made before this version (no settings in it): play counts and playlists merge as before and your settings are left alone.

## Bit depth in Now Playing (#798)
- [ ] On Android 16, or Android 13 to 15 with SDK extension 15 (`adb shell getprop build.version.extensions.t`), play a 24-bit FLAC that was already in the local library before this version, after a rescan: note whether Now Playing and Song info show "24-bit" (MediaStore may leave it blank; local files read by TagLib stay blank, see #798).
- [ ] On Android 11 or 12 (no bits-per-sample column), a local rescan still completes and imports every song; bit depth stays blank.
- [ ] Play a 24-bit FLAC from Jellyfin that was synced before this version, after a library sync: Now Playing's quality line and Song info show "24-bit". An MP3 from the same server shows no bit depth.

## Downloaded songs play offline (#573)
- [ ] Signed in to a Jellyfin, Emby or Plex server, download a song and wait for it to complete. Turn on airplane mode (Wi-Fi and mobile data off), then play the downloaded song: it starts and plays to the end, and seeking within it works. Repeat for a song queued after it that is also downloaded, to check the next track starts.
- [ ] Still in airplane mode, play a song that was not downloaded: it fails to play with the usual error and the queue skips on, rather than hanging.
- [ ] Back online, play the downloaded song again and a non-downloaded one: both play, and the downloads list shows the same size as before (streaming adds nothing to the download cache).

## Notification permission on the first download (#88)
- [ ] Android 13+, fresh install (or Settings, Apps, Notifications off), signed in to a server with Pro or the trial: download a song. The song queues and the system asks to allow notifications once. Deny it: the download still completes and the song plays offline.
- [ ] Download another song afterwards: no second prompt appears, even though the permission is still denied. With Pro lapsed (the paywall opens instead of a download) or a local-only selection, no prompt appears either.

## Crossfade (#570)
- [ ] Settings, Playback: set Crossfade to 6 s and play two songs from different albums: the first fades out as the second fades in near the end. Songs that are consecutive on the same album still play gaplessly with no fade. While casting, no fade happens.

## Favourites reach the server (#497)
- [ ] Jellyfin and Emby: heart a song in the app, then check the web UI shows it as a favourite; unheart it and the web UI clears it.
- [ ] Plex: heart a track and Plex Web shows it rated 5 stars. Unheart it and the rating clears (the clear sends `rating=-1`, which is unverified against a real server). A track you rated 3 stars yourself is left alone when unhearted from a non-favourite state. Server side verified against the Plex test server, 2026-10-05: `rating=10` sets 5 stars and `rating=-1` clears it. The 3-star guard is client logic, not exercised on the server.
- [ ] Heart a song in airplane mode, then go back online: the favourite reaches the server within a few minutes, without relaunching or toggling anything else.
- [ ] Plex: favourite a track rated 3 stars in the 1.0.10 build, then upgrade: after a sync it keeps both its 3 star rating and its heart.

## Incremental library sync (#771)
- [ ] Plex: with the Plex server's library already synced, add or retag one track on the server, return to the app after 15+ minutes: the change appears, and the server's request log (or a proxy) shows the items request carried `updatedAt>>=` and returned only the changed tracks, not the whole library. Server side verified against the Plex test server, 2026-10-05: `updatedAt>>=<ts>` filters the items request (inclusive, and returns nothing past the newest), but the Plex API can't bump a track's updatedAt (title edits, refresh and rating don't), so "only the changed track" is not proven.
- [ ] Jellyfin and Emby: the same check; the change appears on returning to the app without a manual scan.

## Plex transcode replaced by the next song (#907)
- [ ] Plex test server, "S2 Transcode Test" album: queue the 30 s AIFF then the WMA track, play the AIFF, wait about 10 s (the WMA's transcode starts ahead of time), then seek to 0. Watch the server's `/transcode/sessions` and `adb logcat | grep -i transcode`: before the fix the AIFF stops with a 404 (its session was replaced by the WMA's); with it, logcat shows "Transcode replaced, opening it again" and the AIFF plays on from 0 within a couple of seconds, then moves on to the WMA. `support/scripts/plex-transcode-probe.sh` shows the server-side replacement on its own.

## Share diagnostics (#768)
- [ ] Android, Settings → Share debug logs (with debug logging on and something played first): the chooser opens with a log file attached, and the receiving app (e.g. Files or Gmail) can read its contents. With nothing logged, "Log file empty" shows instead and no chooser opens.

## Play Billing 8 → 9.1 (3cb98b130)

Billing is mocked in the JVM tests; the upgrade needs a real Play-signed build on a device with a Play account.
- [ ] Buy Shuttle Music Pro (licence-tester account). The purchase completes and Pro unlocks without a restart.
- [ ] Reinstall (or clear data) and restore purchases. Pro comes back.
- [ ] Trial state: a fresh install shows the trial with the right days left, and when the trial has ended without a purchase the paywall appears.
- [ ] Pro state after a force-stop and a cold start, with the device offline. It stays Pro.

## Subsonic / Navidrome provider (#502)
Sign in with `support/scripts/seed-remote-provider.sh navidrome` (`~/.config/s2-test/navidrome.env`; `S2_SEED_URL` gives the app another address, e.g. a phone tunnelled over USB with `adb reverse`).
- [ ] Sign in through Settings → Sources with a username and password (not the seed script), and once with an API key as the password and no username (servers with `apiKeyAuthentication`). The Sources screen shows the server and the library fills.
- [ ] The transcoded song's Now Playing screen shows the song's own duration, and the seek bar lands where it's dragged.
- [ ] A song already under the cap (e.g. a 96 kbps MP3 with a 128 kbps cap) streams as the original.
- [ ] Cast a Subsonic song, direct and transcoded. It plays on the receiver, and seeking a transcode works.
- [ ] Download a Subsonic song, then play it in airplane mode.
- [ ] A server without the `transcoding` or `transcodeOffset` extensions (e.g. Gonic, Airsonic-Advanced): a capped song transcodes and plays, but isn't seekable; nothing hangs or errors.

## Easier server sign-in (#505)
Plex's sign-in and the local-network suggestions talk to real plex.tv and real servers on the same Wi-Fi, which the JVM tests replace with fixtures and a fake broadcast.
- [ ] Plex: Settings → Sources → Plex → Sign in with Plex opens the browser at app.plex.tv. Approving there brings the app to "Authentication Successful" and the library fills. An account with one server connects straight away.
- [ ] Plex, code on another device: cancel the browser, enter the 4-character code at plex.tv/link on a laptop. The app signs in within a few seconds of approving.
- [ ] Plex with a shared server on the account: the server list shows both, the shared one labelled "Shared with you", and the chosen one is the one that syncs.
- [ ] Plex on the same Wi-Fi as the server: the saved address (Settings → Sources) is the server's local `plex.direct` or LAN address, not the remote or relay one.
- [ ] An existing Plex sign-in from the previous version keeps playing after the update without signing in again.
- [ ] Jellyfin on the same Wi-Fi as the server: the sign-in shows the server under "On your network"; tapping it fills in the address.
- [ ] Emby on the same Wi-Fi as an Emby server: the same suggestion appears (Emby answers "who is EmbyServer?" on UDP 7359).
- [ ] On mobile data, or a network with no server, the Jellyfin and Emby sign-ins show no suggestions and nothing errors.
- [ ] Jellyfin with Quick Connect enabled: "Use Quick Connect" is the filled button above the username and password.

## Android 17 local-network permission (#527)

Android 17 enforces the permission on any app that declares it, as this one does, even while it targets SDK 36, so these apply today.

- [ ] Android 17, a LAN server already set up (Jellyfin, Emby, Plex over `plex.direct`, or Subsonic), permission not granted: opening the app shows the Nearby devices prompt once. Allowing it lets the server connect. After denying, relaunching doesn't prompt again, and Sources says the server needs the permission, with Settings opening the app's system settings; granting there clears the message.

- [ ] Android 17, fresh install: opening the Jellyfin or Emby sign-in shows the Nearby devices prompt (before the "On your network" search; Jellyfin's Quick Connect probe of a LAN address also waits for it). Allowing it shows the suggestions. Tapping Sign in (or Use Quick Connect) on a `192.168.x.x` address signs in without a second prompt. A public HTTPS address, and `localhost`, never prompt; Plex and Subsonic never prompt just for opening.
- [ ] Deny the prompt: the dialog shows the local-network explanation with Retry; Retry then re-asks (or, after two denials, the message points to system settings).
- [ ] Plex with the server on the same Wi-Fi and remote access off, permission not granted: after approving the PIN the Nearby devices prompt appears before the server connects; denying shows the explanation and Retry re-asks.
- [ ] Rotate the phone while the prompt is showing: the sign-in carries on after answering, with no second prompt stacked on the first and no spurious "local network" error from the redelivered answer.
- [ ] Plex with remote access on and the server on the same Wi-Fi, prompt denied: the sign-in still connects, over the remote or relay address.
- [ ] Casting to a Chromecast on Wi-Fi with permission denied: note whether the cast HttpServer (incoming TCP) is blocked.

## Emulator check tooling (#435, #440)

Script-side fixes verified by reading only; run these on a lane to confirm them.

- [ ] `emu-verify.sh --check restore-track-finish` and `--check restore-skip-pause` pass with the paused-position read, and still fail if the restore carried over the finished track's position (#435).
- [ ] After `remote-emu.sh reset` + `seed-test-media.sh library --skip-onboarding` on a fresh lane, the seed's own first import lists all 4 playlists with no extra `s2 IMPORT`; `emu-verify.sh --check voice-search` passes (#440).

## Emby and Jellyfin ALAC downloads (#936, #156)

Needs a server with an ALAC (`.m4a`) song, signed in on each of Emby and Jellyfin in turn, Download quality set to Original (no cap).

- [ ] Download the ALAC song: it finishes and plays with sound. Note what the server's `universal` transcode request with no `MaxStreamingBitrate` returns (`curl -sI` the URL, or the server log): the codec, the container, and whether it sends the file at all or refuses for want of a bitrate. Record Emby's and Jellyfin's answers here; if either refuses or sends ALAC back, the no-cap transcode needs a bitrate.
- [ ] On the server, turn off the user's content downloading, then download the ALAC song: the 401/403 retry saves the same playable transcode (AAC), not the original.
- [ ] Upgrade a device holding an ALAC download made before #156 (silent): after the next app start it downloads again, then plays with sound; a second start doesn't download it again.

## Android Auto behind Shuttle Music Pro (#939)

Needs the Desktop Head Unit (`com.google.android.autosimulator` counts as a car) and a debug build resolving from Play (`support/scripts/s2-debug.sh SET_ENTITLEMENT --es state store`) on a licence-tester account whose trial has ended without Pro.
- [ ] Connect the DHU: the media root shows the single "Upgrade to Shuttle Music Pro" item (not an empty list); tapping it shows the upgrade message as an error, and nothing plays. A voice search ("play <song> on Shuttle Music") is refused the same way.
- [ ] With the DHU still connected on the upgrade item, `SET_ENTITLEMENT --es state pro`: the DHU's root swaps to Artists, Albums, Playlists and Shuffle All without reconnecting. `--es state store` again: it returns to the upgrade item.
- [ ] Fresh install (trial unused), connect the DHU: the library shows straight away, the trial does not start by itself, and the phone app offers the trial on its next open, including after a force-stop in between.

## Paywall and Pro (#380, #940)

Needs a release build (an internal or release-candidate install: a debug build can force the entitlement with `s2-debug.sh SET_ENTITLEMENT`, which would mask a broken restore) on a Play device signed in to a licence-test account. Failed restores draw 1-star reviews in every paid music player sampled, and a January 2026 review said the yearly button did nothing (#372, missing offerToken), so take the seven product IDs one at a time, with only the one under test owned when you restore.

- [ ] For each legacy SKU in turn — `s2_iap_full_version`, `s2_iap_full_version_low`, `s2_subscription_full_version_monthly`, `s2_subscription_full_version_yearly`, `s2_subscription_full_version_yearly_low` — acquire it on the licence-test account (this build's paywall never offers a legacy ID, so buy it from the production 1.0.10 build, which still offers the two `-low` IDs; reactivate the other three in Play Console for the test, then deactivate them again), install the release candidate over it or clear data, open the Shuttle Music Pro screen and tap Restore purchases: Pro unlocks, and the status reads "You already own Shuttle Music Pro through your earlier purchase".
  - 2026-10-14, Pixel 8 Pro: passed for the legacy purchase the owner's account already holds (no order in its Play history, likely a promo code, so the SKU is unknown): clean install of Play-signed 1.0.10 showed the full version, and 2026.10.13 installed over it read the line above. The remaining SKUs and the checks below need a licence-test account without that purchase.
- [ ] With the legacy SKUs active in Play Console, open the paywall as a free user: only Lifetime (`s2_pro_lifetime`) is offered, never a legacy price or the annual `s2_pro` plan.
- [ ] Same for `s2_pro` and `s2_pro_lifetime`: own exactly one, clear data or reinstall, Restore purchases, Pro unlocks.
- [ ] Buy Lifetime (`s2_pro_lifetime`) end to end: the same, Pro unlocks without a restart.
- [ ] A pending purchase grants nothing yet. Buy Lifetime with the licence-test card "Slow test card, approves after a few minutes": once Play's sheet closes, a snackbar says the purchase is pending, the status card reads "Your purchase is waiting for payment…" and the buy button is disabled. Close and reopen the paywall, and tap Restore purchases: it says pending, not "nothing to restore". When the card approves, Pro unlocks without a restart.
- [ ] Repeat with "Slow test card, declines after a few minutes": after the decline the pending status clears once the app returns to the foreground (Play is queried on resume) or after Restore purchases; reopening the paywall alone does not clear it. Then the plans can be bought again.
- [ ] The paywall's first lines read "Your server, offline and in the car" and "Free for music on this phone. Pro is a one-time purchase of $9.99, with a 14-day free trial you start yourself."; the trial or buy buttons stay pinned at the bottom above the navigation bar while scrolling, in light and dark theme and with 3-button navigation.
- [ ] Trial start on the phone: a fresh install with the trial unused, add a server (Settings → Sources → Jellyfin). The trial is offered, not started, at that point; tapping Start 14-day free trial starts it, the server connects and streams, and the Pro screen shows the days left.
- [ ] Trial expiry, no purchase: server libraries stay browsable with a lock and playing a server song opens the paywall, while songs already downloaded keep playing, offline included; local playback, settings and playback speed are untouched, with no nag dialog.
- [ ] Batch tag editing is gated: with the entitlement Free, selecting several songs and choosing Edit tags opens the paywall; a single song's tag editor stays free.
- [ ] ReplayGain is free: with the entitlement Free and the trial used, choosing Track or Album in Settings or the player's sound options applies it with no paywall. Android Auto gating is the DHU section above.
- [ ] With Pro owned, force-stop and cold-start the app with the device offline (Play unreachable): it stays Pro, the cached entitlement failing open.

## Deleting device songs through the system dialog, Android 11+

- [ ] On API 30+, delete a song from the device library, leave the system delete dialog open for more than 10 seconds, then tap Allow: the file is deleted and the song disappears from the library and the queue without a rescan. Repeat with Deny: the song stays. Repeat with "Don't keep activities" on in Developer options, so the app's activity is destroyed behind the dialog: Allow still removes the song.
- [ ] On API 30+, delete a song, then navigate back (or switch tab) while the system delete dialog shows, then tap Allow: the song disappears from the library without a rescan.

## Search → album artwork transition (#431)

- [ ] Tapping an album result in Search animates its cover into the detail hero, and predictive back reverses it; artist results open without a shared transition (the circle thumbnail does not morph into the full-bleed hero).

## Quick Settings tile and widget taps through PlaybackServiceStarter (#761)

- [ ] Add the Shuttle Music Quick Settings tile. With the app force-stopped and a restored queue, tapping the tile starts playback with the media notification showing; a second tap pauses. With an empty library and queue, a tap opens the app.
- [ ] Widget play/pause, release build (R8 and the launcher's own tap can't run on JVM), app swiped away, on Android 13 if possible: a tap starts the restored song with the media notification showing; a second tap pauses it.
- [ ] Widget next, same setup, app swiped away again first: a tap moves to the next song.
- [ ] Widget previous, same setup, app swiped away again first: a tap moves to the previous song, or restarts the current one if it is part-way through.
- [ ] Tap the home-screen widget body (not a button), with the app open and with it force-stopped: the app opens to its main screen (#974 now resolves the launcher activity instead of naming MainActivity).

## Design-audit batch (#984, #988, #991, #1002, #986, #1008, #996)

- [ ] With playback running and the app backgrounded, tap the media notification, the home-screen widget body and the Cast notification (or the Cast controller's expanded view): each opens the full player, not the mini player.
- [ ] Open a route from the player (an artist or album from the overflow menu, or the queue), then press Back: the player rises again. Back from a route opened elsewhere (Library, Search) does not raise it.
- [ ] Navigation motion: pushing a detail screen slides on the shared axis, switching tabs fades through, and predictive back previews the previous screen. Nothing flashes, jumps or stutters at 1x and at 0.5x animator scale.
- [ ] Over a detail screen's hero artwork (album, artist, playlist), the status-bar icons are legible with both light and dark hero artwork, in light and dark theme, and return to the theme's normal appearance on leaving the screen.
- [ ] Open the keyboard in Search, Settings (a text field) and the tag editor: the field sits directly above the keyboard with no gap, and nothing is hidden behind it.
- [ ] The artwork hairline (loaded artwork only, not placeholders) and the detail top-bar icon scrims look right by eye in light and dark theme, over both pale and dark covers.
- [ ] Play a remote stream (Jellyfin, Emby, Plex or Subsonic): the seek bar shows a buffered range ahead of the position, mirrored in RTL. Play a local file: no buffered range shows.

## Landscape phone and tabletop layouts (#1011)

- [ ] Landscape phone, full player: artwork on the left, title, seek bar, transport and actions on the right; nothing sits under the camera cutout or the navigation bar, with gesture and 3-button navigation, rotated both ways.
- [ ] Landscape phone, open the queue from the player: the queue opens beside the controls and the artwork hides; closing it (or back) brings the artwork back. Try 200% font size: the controls column does not clip.
- [ ] Foldable half-opened flat (tabletop): song and artwork above the hinge, transport below it; unfolding fully returns the normal player.
- [ ] Landscape phone, album, artist and playlist detail: art with Play and Shuffle on the left, tracks scrolling on the right, all visible without scrolling the left column; status-bar icons legible in light and dark. Rotate back to portrait mid-list: no crash, scroll position roughly kept.
- [ ] Landscape phone, Library: the small top bar hides on scroll down and returns on scroll up; Search's field and chips do the same, and come back when a new search returns only a few results or the field is focused.
- [ ] Landscape phone, navigation rail: no expand/collapse button.

## Add server resumes after the paywall (#982)

- [ ] Android, no Pro and no trial used: Settings > Sources > Add server, pick Jellyfin. The paywall opens; start the 14-day trial. The paywall closes and the Jellyfin sign-in opens without another tap. Repeat from the Home or Library connect-server sheet, and by buying Pro instead (close the paywall after the thank-you).
- [ ] Same start, but close the paywall without starting the trial or buying. No sign-in opens. Buy Pro later from Settings: still no sign-in opens by itself.

## Upgrade from 1.0.10 as a purchaser (#1024)

Automated: `support/scripts/emu-verify.sh --check legacy-purchaser-offline` seeds the legacy purchase pref with Play disabled and asserts a Jellyfin stream plays, and is refused without the pref. Still manual:

- [ ] On a device with a real 1.0.10 Pro purchase, upgrade to the rewrite with Airplane Mode on before the first launch. Add or open a LAN Jellyfin, Emby, Plex or Subsonic server and play a song: it streams with no paywall. Turn Airplane Mode off and relaunch: Pro is still on and streaming still works.

## Library sync notification (#1027)

- [ ] Android, a server with a large library (8k+ songs): Settings > Sources > the server > Sync now. A "syncing" progress notification appears; leave the app (home, then another app) and the import still completes, with the notification gone at the end and the library updated.
- [ ] Android, the periodic sync (Settings > Library > rescan frequency set, then `adb shell cmd jobscheduler run -f <package> <job id>` for its job on a signed-in server whose library has been imported): it syncs silently with no notification, and `adb logcat` shows no `ForegroundServiceStartNotAllowedException` (#1028, Android 12+).

## Welcome screen on first launch (#1040, #1031)

- [ ] Android, fresh install (`pm clear` or uninstall first): the app opens on the Welcome screen, with no permission prompt at launch. "Use music on this device" shows the real Music and audio prompt; allow it and the library fills. Repeat, denying it: the app lands on the empty library with its access message, no crash.
- [ ] Android, fresh install: Welcome > connect a server opens the server picker over the Welcome screen; pick Emby and sign in. Welcome doesn't come back after the server is added, nor on relaunch. Back from the picker returns to Welcome.
- [ ] Android, upgrade over an existing install with music: no Welcome screen; the library opens as before.

## Library section tabs and the small top bar (Oct 2026)

- [ ] Maestro `support/maestro/device-checks/_library-tab.yaml` still lands on the asked-for section: its swipe moved
  from 17% to 12% of the height for the tab row under the small bar.
- [ ] Swipe between Library sections: the tab row stays pinned, the selected tab scrolls into view, a tap animates the pager.
- [ ] Jump back in on Android and iOS: a shuffled album or playlist tile shows the song it was left on.

## Shared album artwork into album detail (Oct 2026)

- [ ] Android: tap album artwork in the Library grid, the Library list, a Home shelf, Jump back in, an artist's album shelf and a genre page. The artwork flies into the album page header with rounded corners throughout; back (button and predictive gesture) flies it home.
- [ ] Android: an album shown in two Home shelves at once flies only from the tile tapped, with no flicker on the other.
- [ ] Android, Developer options > Remove animations on (or Animator duration scale off): album opens with a plain transition, no flying artwork; switching it back on mid-session restores the flight without relaunching.

## Home section headers and Recent Releases (Oct 2026)

- [ ] iOS: long-press a playable Home shelf header (Recently Added, Recent Releases): the menu shows "Play <title>" and plays it. VoiceOver: the header's actions rotor offers the same Play action.
- [ ] iOS: tap a Home header with a destination (Recently Added, Genre Picks): the whole title row opens it; the chevron sits after the title, no "See All" text. Search's capped groups keep "See All" and expand in place.
- [ ] Android and iOS: Recent Releases lists this year's albums before last year's, and is hidden when the library has none.

## Song copies merged across sources (#1069, Oct 2026)

On the owner's device, with the same albums both as local files and on Emby:
- [ ] Android: each such album lists each song once, with the album's song count, the artist's album count and the Songs list counting it once. Albums held by only one source are unchanged.
- [ ] Android: play a merged song, then the same song from the other source's playlist: its play count goes up by one each time, and a playlist still plays the copy it was given.
- [ ] Android, debug build with MusicBrainz recording ids ignored (`adb shell am broadcast -a com.simplecityapps.shuttle.debug.ACTION_SONG_COPIES -p com.simplecityapps.shuttle.dev --ez use_recording_ids false`; `true` restores them): the plain-tag rule still pairs the local and Emby copies. Note any song it misses: the server changing a length, track number or artist joining is what this exposes.

## Copy fallback when a song's copy can't play (#1069 step 2, Oct 2026)

Same setup (songs held locally and on Emby). Fallback is silent; the load-failure UI shows only when every copy fails.
- [ ] Android and iOS: delete a merged song's local file (outside the app), play it: it plays from Emby without a skip, and the next play goes straight to Emby. Rescan with the file restored: the local copy is chosen again.
- [ ] Android and iOS: stop the Emby server (or block it) with a merged song whose chosen copy is on Emby: it falls back to the local file; once Emby is back, Emby copies are chosen again with no rescan (connection failures don't mark a copy).
- [ ] Android and iOS: kill the network mid-song on an Emby copy: playback resumes on the local copy at the same position.
- [ ] Android: switch between Wi-Fi and mobile data with different streaming quality caps: copy ranking follows the switch for the next song.
- [ ] iOS: a truncated or non-audio file marks its copy missing; a captive-portal page or full disk does not.

## Song copies UI (#1069 step 3, Oct 2026)

Same setup (albums held locally and on Emby), merging on.
- [ ] Android and iOS: a merged album's header reads "2 sources"; song rows carry no badge. Turn "Merge copies across sources" off: the count goes and "Preferred copy" greys out.
- [ ] Android and iOS: Song Info on a merged song lists both copies with format, bitrate and sample rate, the playing copy marked Playing, and a footnote on how it was chosen. Stop Emby: its row greys to Unreachable but stays listed.
- [ ] Android and iOS: the song menu's "Play from…" lists only copies that can play now and ticks the current one; picking the other plays it in place, keeping the queue (also with shuffle on). With Emby stopped, "Play from…" is gone.
- [ ] Android and iOS: "Make primary" on the Emby copy: it plays from Emby next time and Song Info marks it Primary; "Use automatic choice" restores the local copy.
- [ ] Android and iOS: album menu "Primary source" lists Automatic, then each source with "n of m songs"; choose Emby: the album's songs play from Emby; Automatic undoes it.
- [ ] Android and iOS: "Preferred copy: Best quality" picks the higher-bitrate copy when the Emby one is better.
- [ ] Now Playing's "Play From" (iOS) and the song menu from the queue (Android) offer the copies for a queued merged song.
- [ ] iOS: screenshots of Song Info with copies and the Play From menu for the docs (not taken by the worker; needs this library).

## Calmer player

On a real phone, with a library that has long artist and album names.
- [ ] Android: tap the artist line, then the album line, in the player. Each opens its own page, with no mis-taps on the neighbouring line or the seek bar below.
- [ ] Android: long-press the song title. It copies the title to the clipboard.

## Android search results layout
- [ ] Android: search with the keyboard up, drag the results (and the recent searches): the keyboard hides at once and the list does not jump.
- [ ] Android: Top Result is a song: no Play button, a tap plays it. Artist, album, genre or playlist: the Play icon button plays without opening it, and the overflow button opens the actions.
- [ ] Android: at the largest font size the Top Result card wraps its text and nothing is cut off.

## Lost folder grant (#1235)

Install 1.0.10 with a folder added through the system picker, scan, then upgrade to this build.
- [ ] Android: after the upgrade the folder's songs are still in the library. Sources > This device lists the folder as "Access removed. Tap to fix", and tapping it offers "Grant access again", which reopens the folder picker.
- [ ] Android: play one of those songs before re-granting: the player says it lost access to the folder and tapping the message opens Sources, not a generic "can't play" error. After re-granting the same folder, the song plays and a rescan keeps every song.

## Whole-library queue memory (#1197: #1242, #1243, #1244)
- [ ] On a large library (10k+ songs, merging on), play all, then check Android Studio's memory profiler or `adb shell dumpsys meminfo com.simplecityapps.shuttle.dev`: Java heap stays well under the pre-#1242 build's on the same device, and no OOM after an hour of skipping.
- [ ] Kill the app with that queue and reopen: the queue restores in order, a song excluded since it was saved is gone, and artwork reloads for the current and next songs.
- [ ] Edit the tags of the playing song (merged across two sources): Now Playing, the notification and the queue show the new tags.
- [ ] Cast handover with the whole-library queue: start casting mid-queue and stop again; position, queue and artwork carry over both ways.
- [ ] Open an artist page on the large library: it appears without a visible delay compared with the previous build.

## Server sign-in (#1248, #1251, #1252, #1253)

Needs a real Plex server (with a second Plex account it is shared to, and a managed Home user), a Jellyfin server and an Emby server.
- [ ] Android and iOS: Plex sign-in against a server reachable only on the LAN (remote access off): it connects at the LAN address and the library syncs.
- [ ] Plex: does the server's `/identity` `machineIdentifier` equal the plex.tv resource's `clientIdentifier`? If not, connecting at a typed address reports the wrong server. Record both values.
- [ ] Plex: does `https://<LAN IP>:32400` work, or only the `*.plex.direct` name? Record which, since the typed-address path builds both.
- [ ] Plex: sign in as the managed Home user. Record what `/resources` returns (a token per server or none), and check the app shows a server or "not shared" accordingly.
- [ ] Plex: revoke the share from the owner account while the second account is signed in, then sign in again: it says the server rejected the sign-in and saves nothing, with no endless spinner.
- [ ] Android and iOS: stop the Plex server, then open Sources: the Plex row says the server is unreachable in Plex's own words, and a typed address shows "Connecting to <server>…" then the unreachable message with the form kept.
- [ ] Emby: `curl http://<emby>:8096/System/Info/Public` and record the body. Does it have `ProductName`, and what does it say? Adding it as Emby works; adding it as Jellyfin says it looks like an Emby server and offers to add it as Emby.
- [ ] Jellyfin: type the address without a scheme or port (just the host): sign-in finds the server and the saved address is the one that answered.
- [ ] Jellyfin: type an address where nothing listens: "Nothing answered at that address". Type the address of another web server (a router page): "Something answered at that address, but it isn't a Jellyfin server."

## Back twice from now playing (#1272)
- [ ] Android: open an album, tap a song, open now playing and press back twice quickly, with the back button and with the back gesture: the player collapses, the album closes and nothing replays.

## Large queue in the car (#1296)

Play all on a library of over 400 songs.
- [ ] Android Auto or Bluetooth: jump far down the queue on the phone. Record how long the car's list takes to show the songs around the new one.
- [ ] Android Auto or Bluetooth: pick a song from the refreshed list: that song plays.

## Folder art through a folder grant (#1262)

- [ ] Samsung, Android 13+, "This device" library: add the music folder again under "Scan only these folders". Albums with a `cover.jpg` or `folder.jpg` show it. If not, share debug logs and keep the "No artwork: …" lines.
- [ ] Emulator lane, Android 13+: `emu-verify.sh --check folder-art` passes for both scanners. Its first run is outstanding, and so is the "before" run: with `FOLDER_ART_SCANNER=Shuttle` it should fail on a build of a14755460, which confirms the cause.

## Device songs and music access (#1236)

- [ ] Android 13+ (and 17 if to hand), "This device" library, once with each scanner (Shuttle's own and MediaStore): play a few songs, including one on an SD card if there is one. Then revoke Music and audio access in system settings, reopen the app and play one: the player says Shuttle Music needs access to your device's music, and the songs are still in the library.

## Missing folders and music access in Sources (#1299, #1300)
- [ ] Android: add a folder under Settings > Sources > This device, scan, then rename the folder in Files and reopen Sources: the folder reads "Folder not found. Tap to fix". "Pick folder again" on the renamed folder replaces the old entry and its songs play.
- [ ] Android: a folder on an SD card, card ejected: the folder is not listed as missing and its songs stay in the library.
- [ ] Android: turn off music access in system settings and return to Sources: This device says "Needs access to your music". Allowing it, from the prompt or (after refusing twice) through system settings, clears the message without leaving the screen.

## Synced lyrics panel (#995)
- [ ] With TalkBack on, open Lyrics on a song with timed lyrics while it plays, and move through the lines: note whether the list following the song pulls focus or the reading position away. Only a finger drag pauses the following today.
- [ ] Scroll the lyrics back to the top and keep pulling down: the panel closes, and an ordinary scroll up does not close it.
- [ ] With animations removed in accessibility settings, the list jumps to the next line without scrolling.

## Deleting local songs on Android 9 (#1368)
- [ ] Android 9: delete a song stored on the device: the file and its MediaStore row are both gone.
- [ ] Android 9 with an SD card: delete a song on the card: it is reported as not deleted and stays.
