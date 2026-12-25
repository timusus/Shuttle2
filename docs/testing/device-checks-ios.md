# Device checks (iOS)

Checks that need a real iPhone or iPad, real audio, or a real CarPlay head unit or server setup, and that the
simulator can't cover. Work through them on a debug or TestFlight build, tick them off, and file anything wrong with
`/note`. Remove ticked items once a release ships. The Android checks are in [device-checks.md](device-checks.md).

## iOS Now Playing parity (#621)

- [ ] iPhone: the AirPlay button lists the AirPlay speakers and moves playback to one.
- [ ] iPhone: in the queue, Edit then drag a song to reorder it; swipe one away and Undo brings it back; Clear and Undo.
- [ ] iPhone: heart the playing song; it shows in Favorites and stays hearted after relaunch.
- [ ] iPhone: play a queue at 1.5x, shuffle on, repeat all; pause mid-song, kill and relaunch; the same queue, song, position, speed and modes come back, paused.
- [ ] iPhone: Go to Album and Go to Artist from the Now Playing menu close the player and open that screen.

## iOS UI polish (#624)

- [ ] iPhone (iOS 26): minimise the tab bar by scrolling; the mini player's title and artist stay legible over light and dark artwork.
- [ ] iPhone: the mini player is hidden on a fresh install with nothing queued, and appears as soon as a song plays.
- [ ] iPhone: Now Playing's backdrop takes the artwork's colours; the transport controls and queue read clearly over it.
- [ ] iPhone: "Dos mundos (final)" and other albums without server artwork show artwork (S2 API fallback).
- [ ] iPhone (iOS 26): Library's title is inline and the chip rail stays visible and tappable under the glass bar; switching Artists back to another list works.
- [ ] iPhone (iOS 18): Library's Genres and Playlists titles aren't faded at rest.
- [ ] iPad: Now Playing, the mini player and Library lay out well in regular width, and in Split View.

## iOS system Now Playing artwork and the Shuttle Music name (#640, #641)

- [ ] iPhone: play a Jellyfin song, then lock the phone; the lock screen and Control Center show its cover, and skipping to the next song swaps the cover.
- [ ] iPhone: the home-screen label reads "Shuttle Music"; Android's launcher label and the playback notification channel do too.

## iOS Sources, Settings and Home (#645, #646)

- [ ] iPhone and iPad: during an import, the activity's "Open Sources" opens Sources (from Library and from Home).
- [ ] iPhone: Sources reads clearly in light and dark; tapping a server opens its detail with status, address and user, and Scan and Sign In Again work.
- [ ] iPhone: removing a server (swipe or the detail's Remove Server) asks first; adding the same server again starts from an empty sign-in. Android: removing a server and adding it again also starts empty.
- [ ] iPhone: Settings keeps the ReplayGain pre-amp; the Equalizer keeps its own Preamp.
- [ ] iPhone: Home starts at Jump back in with no Continue card; genre tiles use calm tones that match Android for the same genre; missing artwork shows a neutral grey placeholder in light and dark.

## iOS Library and Now Playing polish (#643, #644)

- [ ] iPhone: Library opens on the category used last, even after relaunch; there are no category cards.
- [ ] iPhone: dragging the category chips up or down doesn't move them or start a refresh; pulling the list below still refreshes.
- [ ] iPhone: genres and playlists show a 2x2 cover mosaic; the A–Z strip is in the same place in list and grid; every category's title lines up.
- [ ] iPhone: each Library list starts with a Shuffle row that shuffles that list; there's no Shuffle in the top bar.
- [ ] iPhone: loading placeholders look like rows in list mode and tiles in grid mode.
- [ ] iPhone: Now Playing has four bottom buttons; Audio holds speed and the Equalizer; repeat off, all and one look different.
- [ ] iPhone: tapping the artist or album line opens it; the heart is at the top; long-pressing the cover offers Add to Playlist, Go to and Exclude.
- [ ] iPhone: the queue reads as one list with Now Playing, Up Next and Played headers.
- [ ] iPhone: Search shows recent searches when empty; results group into Top result, Songs, Albums, Artists and more, with See all; type chips filter; tapping a song plays it and a result opens it.

## iOS lock screen and Control Center in sync with the player (#691)

- [ ] iPhone: pause in the app, then lock the phone. The lock screen shows a play button and a frozen elapsed time; Control Center shows the same. Play from the lock screen; the app's mini player shows it playing.
- [ ] iPhone: pause from the lock screen, from AirPods (double-tap or stem) and by unplugging wired headphones. Each time the lock screen and the app agree it's paused, at the same position.
- [ ] iPhone: during a phone call or Siri, playback pauses and the lock screen shows it paused; after a short interruption it resumes and both show it playing.
- [ ] iPhone: skip next and previous from the lock screen, and let a song play into the next. The title, artist, album, artwork and duration change together, and elapsed time starts from 0:00 rather than the previous song's position.
- [ ] iPhone: scrub on the lock screen, playing and paused. The app jumps to the same place and the lock screen stays there.
- [ ] iPhone: let the queue play to its end. The lock screen shows it paused at the end, not still playing.
- [ ] iPhone: a song without a duration tag shows a scrubber with the stream's length, as the app does.
- [ ] iPhone: pause a few seconds before the end of a song on a gapless album, wait, then play. The elapsed time carries on from where it paused (no jump), and the next song starts on time with the title, lock screen and elapsed time changing together. The engine's output is paused while paused, so this checks its clock survives the restart.
- [ ] iPhone: start a phone call (or play in another app that takes the audio exclusively), then press play in S2 from the app and from the lock screen. Nothing plays, the app doesn't crash, and both the app and the lock screen stay paused; after the call, play works.

## iOS Bluetooth route changes (#714, #715)

Stream the logs while testing: `log stream --predicate 'subsystem == "com.simplecityapps.shuttle2"' --level info`
(category `playback`) shows each command with its source, state change and pause.

- [ ] iPhone with Bluetooth headphones: a minute into a song (without pausing first), switch output mid-track: turn the headphones off and on, or pick the speaker then the headphones again in Control Center. Playback carries on (or, once disconnected, pauses) at the position it was heard, never back at 0:00; play resumes from there.
- [ ] iPhone with Bluetooth headphones: press the headphones' volume keys up and down several times while playing. Playback never pauses.
- [ ] iPhone with Bluetooth headphones: turn the headphones off (or walk out of range) while playing. Playback pauses and doesn't come back on the speaker; reconnecting doesn't resume it either.
- [ ] Connect/disconnect Bluetooth or a USB DAC mid-song: playback continues at the same position (#813)

## iOS buffering on a stalled stream (#963)

- [ ] iPhone on a slow stream (throttle with Network Link Conditioner): while the spinner shows mid-song, seek. The spinner stays until playback resumes at the new position.
- [ ] Emby FLAC with metered cap forced to 320 over wireless CarPlay, no repeated pauses (#950).

## iOS sleep timer "end of song" (#953)

- [ ] iPhone, an album playing gaplessly: set the sleep timer with "end of song" on. It pauses on the song's last moment, with none of the next song heard, and Now Playing still shows the finished song.

## iOS Now Playing (#747)

- [ ] iOS Now Playing More button press highlight matches the heart (#747)

## iOS offline downloads (#759, #858)

- [ ] iOS, signed in to a server with Pro or the trial: start downloading an album, swipe the app away mid-download, then relaunch. The downloads that were running finish or resume, none is stuck as downloading, and the finished songs play offline.
- [ ] Start downloading an album, then lock the phone or switch to another app until it would finish. Return: the songs show Downloaded without reopening the album, and play in airplane mode.
- [ ] Download a song, Remove Download, then at once Download it again. It ends up Downloaded exactly once and plays offline; the removed copy does not reappear or cancel the new one.
- [ ] Download a song that is already downloaded again (or Download from an album that contains it). The song stays playable throughout, with no duplicate or empty file, and plays offline afterwards.
- [ ] With a song downloaded, let the trial lapse (or use a sandbox account without Pro) and play it: it plays, offline too. A song that is not downloaded opens the paywall (#858).

## iOS Last.fm scrobbling (#503)

- [ ] iOS build with the Last.fm keys: Settings > Playback & sound shows Scrobbling; a build without them hides the row.
- [ ] Scrobbling > Sign in opens last.fm in Safari. Approve, switch back: the screen reads "Signed in as <name>" without tapping anything. Pulling down Notification Centre while awaiting approval does not try to finish.
- [ ] Play a song past half its length (or 4 minutes): it appears on the last.fm profile within a minute, and Now Playing shows there while it plays.
- [ ] In airplane mode, play two songs through, then turn the network back on and reopen the app: both scrobbles arrive once, with their original times.
- [ ] Sign out: the screen reads "Not signed in", and later plays don't reach last.fm.

## iOS widgets, Siri and Shortcuts (#758)
Needs the App Group (`group.com.simplecityapps.shuttle.dev` / `group.com.simplecityapps.shuttle`) and the `.widgets` bundle ids registered in the developer portal.
- [ ] Add the Now Playing widget (small and medium) to the Home Screen. It shows the playing song, its artist and cover; its play/pause button pauses and resumes the app, and the button and the in-app player change together. Medium's Next skips.
- [ ] With nothing queued (a fresh install with a library), the widget says Not Playing and its play button shuffles the library.
- [ ] Lock Screen: the rectangular, circular and inline widgets show the song and their buttons play and pause, with the screen locked.
- [ ] iOS 18: add the Play or Pause control to Control Center and to the Action button. It plays and pauses and shows the state the app is in.
- [ ] Siri: "Shuffle Shuttle Music", "Play or pause Shuttle Music", "Next song in Shuttle Music" and "Play Road Trip in Shuttle Music" (a playlist's name) each do what they say, with the app in the background and after it was swiped away.
- [ ] Spotlight: searching "Shuttle" lists the app's shortcuts; Shortcuts lists the four actions, and Play Playlist offers the library's playlists.
- [ ] Clear the queue: the widgets go back to Not Playing.

## iOS light-mode detail heroes and artist nav title (#744, #635)

- [ ] Light mode, iOS 26 and iOS 18: open albums with gold, navy, green and beige covers. The hero carries a wash in the cover's hue, and the Play, Shuffle and artist-line text stay readable. Dark mode looks as before.
- [ ] iOS 26: the Shuffle capsule (Liquid Glass, `.glassProminent`) text stays readable over the light-mode wash.
- [ ] iOS 26, light mode: on an artist with a photo, scroll until the title moves into the nav bar. Over the photo it's white; past the photo it's dark and readable.

## iOS CarPlay (#692)

Needs a real head unit (or a wired CarPlay dongle) and a signed device build, so it waits on the App Groups signing fix (#917).

- [ ] The car's home screen shows "Shuttle Music" with its icon; opening it shows the Home, Albums, Artists, Playlists and Songs tabs (fewer if the car allows fewer).
- [ ] Launch from the car with the app not running on the phone: every tab fills in; none stays on Loading.
- [ ] Home: Shuffle All shuffles the library; a Jump Back In row resumes where it left off and shows its progress; a suggestion row plays.
- [ ] Albums, Artists and Playlists each open a song list with Shuffle first; tapping a song plays the list from it, Shuffle shuffles it, and Now Playing opens.
- [ ] Songs: Shuffle All, then the library's songs (capped to the car's limit); tapping one plays from it.
- [ ] Rows show artwork (a playlist shows its first song's cover); a list long enough to hit the car's item limit doesn't fail to open.
- [ ] Now Playing: play, pause, skip and seek work; the shuffle and repeat buttons toggle and their icons follow the phone; Up Next lists the queue from the current song and tapping one plays it.
- [ ] Unplug mid-song: playback carries on (or pauses, per the route rule) and reconnecting refills the tabs.
- [ ] Phone locked, play an album for 15+ minutes over CarPlay: the car's progress and the phone's position keep moving. Podcasts saw the engine's render-clock reads fail for most of an episode in exactly this setup while the audio played on (its `ClockStallDetector`, 2026-09-18); S2's Playback package has no such detector, so if the position freezes, `sudo log collect --device` (the `playback` category) and file it.

## iOS play-start latency (#822), needs an iPhone and a Jellyfin server

Stream the logs while testing: `log stream --predicate 'subsystem == "com.simplecityapps.shuttle2" AND category == "playback"' --level info`.
Each load, skip or seek that plays prints one `time to first audio: song <id>, <n> ms` line, timed from the player's load
or play to the player's first audio at the speaker. A resume prints none; a skip onto a song already decoded ahead prints
a short time. Time before the load (the tap, building the queue) isn't in it.

- [ ] Tap-to-load gap: on a Jellyfin or Emby library of at least a few thousand songs, tap a song in Songs, then one inside an album, then one in a large playlist, five starts each from a cold queue, timing each from the tap to the sound by ear or screen recording. Compare that with the `time to first audio` line. If the gap is regularly over about 300 ms and grows with library or playlist size, opening the tapped song before the queue is built is worth doing; if it stays near zero, close the idea.
- [ ] Jellyfin `/universal` against `static=true`: on a Jellyfin server (not Emby), start ten different songs on Wi-Fi with the current build and note the median `time to first audio`. Then change `MediaBrowserAuthenticationManager.universalPath` (`:android:mediaprovider:server`) to request `static=true` for direct-play formats, rebuild and repeat on the same songs. Keep the change only if that median drops clearly with no format that stops playing; it also changes Android's stream URL, so play a FLAC and an MP3 on Android before landing it.

## iOS queue keeps played songs (#1021)

- [ ] iOS, play an album, skip ahead a few songs, open the queue from Now Playing. It opens at the playing song with the Played songs dimmed above it (scroll up to see them) and Up Next below; the pinned header doesn't cover the playing row. Tap a played song: it plays and becomes Now Playing.

## iOS letter index while scrolling (#1019)

- [ ] iOS, Library Songs, Albums (list and grid) and Artists sorted by name: fling hard, then touch a letter on the A–Z strip while the list is still moving. The list stops and jumps to that letter on the first touch; dragging along the strip keeps jumping. Repeat in a playlist or other screen with the index to check it stops the right list.

## iOS #1020

The app now plays through AudioPlaybackKit's `Player`. Stream the logs while testing:
`log stream --predicate 'subsystem BEGINSWITH "com.simplecityapps"' --level info`.

- [ ] iPhone: play a gapless album (a live album or a DJ mix) across at least three track changes. No gap or click at the joins; the title, lock screen and elapsed time change together at each.
- [ ] iPhone, during playback: reorder, remove and add ("Play next") songs in the queue, then turn shuffle on and off. The current song plays on uninterrupted and the next song played is the one the queue shows next.
- [ ] iPhone: set the sleep timer to "end of track" mid-song. Playback pauses at the end of that song, with the next song shown and ready; play continues from its start.
- [ ] iPhone: while playing, take a phone call, then hang up; ask Siri something, then dismiss it. Playback pauses for each and resumes after. Unplug wired headphones (or turn off Bluetooth ones): playback pauses and stays paused.
- [ ] iPhone, locked: play, pause, next, previous and scrub from the lock screen and Control Center. Each takes effect, and the title, artwork, elapsed time and play/pause button follow.
- [ ] iPhone, locked, a music song: the lock screen shows next and previous. Previous more than 2 s in restarts the song; within 2 s it goes back a song. Next on the queue's last song goes to its first.
- [ ] iPhone, locked, an audiobook (an `.m4b` or a file under an "audiobook" folder) and a podcast episode: the lock screen shows skip back 10 and skip forward 30 in place of previous and next; each moves that far in the song. Back to a music song: next and previous return.
- [ ] iPhone: set the speed to 1.5× in the Audio sheet; the lock screen's elapsed time runs at 1.5×. Long-press the lock screen's play button (or use the rate control where shown) to pick a speed: the in-app speed follows.
- [ ] CarPlay (Pro): play, pause, next, previous and scrub from the Now Playing template, for a music song and an audiobook (skip ±N there). Each takes effect; title, artwork and elapsed time follow.
- [ ] iPhone, playing: take a phone call and hang up. Playback pauses, the lock screen shows play during the call, and playback resumes after with the lock screen back to pause.
- [ ] iPhone, playing: switch the output to an AirPlay speaker from Control Center. Playback continues on the speaker, and the lock screen's controls and elapsed time still work.
- [ ] iPhone: play a song from Jellyfin and one from Subsonic (Navidrome), on Wi-Fi and on cellular. Each starts, seeks and moves on to the next song.
- [ ] iPhone, on cellular with a quality cap that forces a transcode: play a song from Jellyfin, one from Plex and one from Subsonic. Each shows the song's full duration; scrub forward and back several times: playback resumes within a couple of seconds at the scrubbed point, and the elapsed time stays right through to the end, which moves on to the next song.
- [ ] iPhone, the same transcode mid-song: turn on Airplane Mode for ~10 s, then off. Playback resumes at the point it stopped, not from the start and not on the next song.
- [ ] iPhone, after the trial ends: play a paywalled track. It doesn't play and the paywall shows, with no crash and no stuck loading state; a free track still plays.

## iOS media services reset, ReplayGain and EQ (#814)

- [ ] iPhone, while playing: Settings app → Developer → Reset Media Services. Playback stops without a crash and the app shows it paused on the same song and position; play carries on from there, and the lock screen controls still work.
- [ ] iPhone, two albums tagged with ReplayGain at clearly different loudness: Track evens out the songs, Album keeps the differences within an album, Off plays them as recorded. Switch modes while playing: no click or dropout, and the change is heard by the next song at the latest.
- [ ] iPhone, on the built-in speaker and then on a USB DAC: turn the Equalizer on and boost the bass, then turn it off. Both outputs change audibly each way, with no crackle or distortion at high volume.

## iOS transcode format (#893)
- [ ] Transcode format Opus, iOS: Jellyfin, Emby and Subsonic play a progressive Opus transcode and a seek re-opens it at the right place; Plex stays MP3.

## iOS share diagnostics (#768)
- [ ] iOS device build, Settings → Share diagnostics: the share sheet offers shuttle-diagnostics.txt; save it (Files) or mail it to yourself and open the file: the Swift `Logger` lines are readable text, not `<private>` (unified-log redaction must not have stripped the message bodies).

## iOS search results layout
- [ ] Search with the keyboard up: scrolling the results dismisses the keyboard straight away.
- [ ] Search: filter chips and "See All" are easy to hit with a thumb (44pt targets); a tap just above or below a chip still selects it and does not scroll the list.
- [ ] Search at an accessibility text size (Settings → Display → Larger Text): the Top Result card stacks its Play button under the text and the subtitle is not cut off.
- [ ] Top Result is a song: the card has no Play button and a tap plays it. Artist, album, genre or playlist: the Play button plays without opening it.
- [ ] Library: the category chip rail is not noticeably taller than before. Playlists, queue and artist pages: section titles are black (white in dark mode), and headers with "See All" are not oddly tall.
