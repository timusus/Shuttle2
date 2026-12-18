#!/usr/bin/env bash
# Fetches the store-art inputs for each album in albums.tsv, outside git:
#   build/store-art/raw/<mbid>.jpg      the 1200 px front from the Cover Art Archive
#   build/store-art/tracks/<mbid>.tsv   track number and title, from MusicBrainz's first official release
#
#   support/store-screenshots/fetch-art.sh [--refresh]
#
# Existing files are kept unless --refresh. MusicBrainz asks for at most one request a second and
# a descriptive User-Agent; the agent names the app's site, no person.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
OUT="$REPO/build/store-art"
UA="ShuttleMusicStoreArt/1.0 ( https://shuttlemusicplayer.com )"
REFRESH=0
case "${1:-}" in
  --refresh) REFRESH=1 ;;
  "") ;;
  -h|--help) sed -n 2,9p "$0"; exit 0 ;;
  *) echo "fetch-art: unknown argument $1" >&2; exit 2 ;;
esac

mkdir -p "$OUT/raw" "$OUT/tracks"

# get <url> <dest>: retries the 503s MusicBrainz returns when it is throttling.
get() {
  local attempt
  for attempt in 1 2 3 4 5; do
    if curl -fsSL --max-time 60 -A "$UA" -o "$2.part" "$1"; then
      mv "$2.part" "$2"
      return 0
    fi
    sleep $((attempt * 3))
  done
  rm -f "$2.part"
  return 1
}

failed=0
while IFS=$'\t' read -r artist album year genre mbid; do
  case "$artist" in ''|'#'*|artist) continue ;; esac
  cover="$OUT/raw/$mbid.jpg"
  if [ "$REFRESH" = 1 ] || [ ! -s "$cover" ]; then
    if get "https://coverartarchive.org/release-group/$mbid/front-1200" "$cover"; then
      echo "fetch-art: cover  $artist - $album"
    else
      echo "fetch-art: no cover for $artist - $album ($mbid)" >&2
      failed=$((failed + 1))
    fi
  fi

  tracks="$OUT/tracks/$mbid.tsv"
  if [ "$REFRESH" = 1 ] || [ ! -s "$tracks" ]; then
    json="$OUT/tracks/$mbid.json"
    if get "https://musicbrainz.org/ws/2/release?release-group=$mbid&status=official&inc=recordings&limit=10&fmt=json" "$json"; then
      # The earliest official release with the most common track count, first medium: the
      # tracklist most listeners know, not a promo or a deluxe edition.
      if python3 -I -c '
import collections, json, sys
releases = json.load(open(sys.argv[1]))["releases"]
releases = [r for r in releases if r.get("media") and r["media"][0].get("tracks")]
counts = collections.Counter(len(r["media"][0]["tracks"]) for r in releases)
common = max(counts, key=lambda n: (counts[n], n))
releases = [r for r in releases if len(r["media"][0]["tracks"]) == common]
releases.sort(key=lambda r: r.get("date") or "9999")
for t in releases[0]["media"][0]["tracks"]:
    print("%s\t%s" % (t["position"], t["title"]))
' "$json" >"$tracks"; then
        rm -f "$json"
        echo "fetch-art: tracks $artist - $album ($(wc -l <"$tracks" | tr -d ' '))"
      else
        rm -f "$tracks"
        echo "fetch-art: unreadable tracklist for $artist - $album ($json)" >&2
        failed=$((failed + 1))
      fi
    else
      echo "fetch-art: no tracklist for $artist - $album ($mbid)" >&2
      failed=$((failed + 1))
    fi
    sleep 1.1
  fi
done <"$HERE/albums.tsv"

[ "$failed" = 0 ] || { echo "fetch-art: $failed fetch(es) failed; re-run to retry" >&2; exit 1; }
echo "fetch-art: done -> $OUT/raw, $OUT/tracks"
