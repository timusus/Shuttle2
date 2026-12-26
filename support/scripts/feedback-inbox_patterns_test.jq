# Checks the redaction and the outgoing check on invented text. Run by feedback-inbox_test.sh as
# jq -nr -L <this directory> --slurpfile blocks <rendered cases>; prints one line for each failure.
# With --arg mode cases, prints the renderer's input instead.
include "feedback-inbox-names";

# Each holds SECRET-like text built around "Zq", which must be gone afterwards.
def secrets: [
  "GET /library?X-Plex-Token=Zq7xKfake&type=1",
  "x-plex-token: Zqfake",
  "MediaBrowser Client=\"Shuttle\", Token=\"0123456789abcdef0123456789abZqcd\"",
  "MediaBrowser Token=\"0a1b2c3d4e5f60718293a4b5c6d7Zqe8\"",
  "{\"AccessToken\":\"Zqfake\",\"n\":1}",
  "{\\\"password\\\": \\\"Zqfake\\\"}",
  "\"password\": \"a,b; Zq c\"",
  "API_KEY=Zqfake", "api key: Zqfake", "apikey='Zqfake'", "Password : Zqfake", "client_secret=Zqfake",
  "my password is Zqfake12", "token%3DZqfake%26x",
  "Authorization: Basic Zqfake==", "authorization = MediaBrowser UserId=\"1\", Token=\"Zqfake\"",
  "sent Bearer Zqfake99 twice", "bearer Zqfakefakefakefakefake",
  "it logged xK3_9sTzP-qy8sWnMZqA then stopped", "hash 9f86d081884c7d659a2feaa0c55ad015Zq",
  "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ6cSJ9Zq0b1c2d3",
  "password: Zq&fake,x",
  "join discord.com/channels/12/Zq", "cdn.discordapp.com/attachments/Zq", "discord.gg/Zq", "DSC.gg/Zq",
  "mail Zq.fake＠example.com", "ask ＠Zqfake", "at /Users/Zqfake/Music", "at /home/Zqfake/music", "C:\\Users\\Zqfake\\Music" ];

def addresses: [ "fe80::1ff:fe23:4567:890a", "2001:db8:0:0:0:ff00:42:8329", "2001:db8::1", "aa:bb:cc:dd:ee:ff" ];

# Ordinary report text, which must come through untouched.
def ordinary: [
  "version 1.0.10-beta2 build 26122601 on SM-S918B, Android 15, API 35", "app-arm64-v8a-release from 2026-12-26 10:11:12",
  "Secret Garden, Bearer of Bad News, The Token Song, Password (Remix), 99 Luftballons, Blink-182",
  "at com.simplecityapps.playback.Media3PlaybackServiceConnectionManager.onCreate(Media3PlaybackServiceConnectionManager.kt:120)",
  "ExoPlayerImplInternal2 Mp3DecoderFactoryProvider HTTP2ConnectionPoolManager H264VideoRendererFactory",
  "java.lang.IllegalStateException: Foo::bar at androidx.media3.exoplayer.ExoPlayerImplInternal.handleMessage",
  "01-Some_Artist-Long_Album_Name-Track_07 Pixel_7_Pro_API_34_x86_64 Screenshot_20261226-101010_Shuttle",
  "I forgot my password and the token expired", "my password is wrong", "3:45 into the song, 16-bit 44.1kHz flac" ];

if $mode == "cases" then
  {discord: [], nicks: [], play: [(secrets + addresses + ordinary) | to_entries[]
    | {ref: "p\(.key)", ts: "2026-01-01T00:00:00Z", starRating: 1, authorName: null, text: .value}]}
else
  ([$blocks[0][] | .text | sub("^[^\n]*\n> "; "")]) as $out
  | (secrets | length) as $s | (addresses | length) as $a
  | (secrets | to_entries[]
     | (select($out[.key] | test("Zq")) | "not redacted: \(.value) -> \($out[.key])"),
       (select($out[.key] | test(leak)) | "redacted text still refused: \($out[.key])"),
       (select(.value | test(leak) or test("discord|dsc|ask"; "i") | not) | "not refused in an item: \(.value)")),
    (addresses | to_entries[]
     | select(($out[$s + .key] | test("[0-9a-f]:")) or (.value | test(leak) | not)) | "address: \(.value) -> \($out[$s + .key])"),
    (ordinary | to_entries[]
     | (select($out[$s + $a + .key] != .value) | "changed: \(.value) -> \($out[$s + $a + .key])"),
       (select(.value | test(leak)) | "refused: \(.value)")),
    # Hostile text that a pattern with unbounded repeats would take minutes over.
    (("token" * 4000, "aA1" * 7000, "a_" * 10000, "fe:" * 7000, "password is " * 2000, "\\\"token\\\"" * 2000)
     | test(leak) | empty)
end
