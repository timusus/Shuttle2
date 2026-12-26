# Kanji reading table

The first two kana of kanji words, for the letter index (#1305).

- **Inputs:** IPADIC 2.7.0 and Kuromoji IPADIC 0.9.0, downloaded and checksummed into `build/kanji-index/`.
- **Command:** `support/kanji-index/generate.sh` (bash, Python 3, JDK 17+).
- **Output:** `android/domain/src/commonMain/resources/com/simplecityapps/shuttle/sorting/kanji-readings.bin`: the raw size
  (4 bytes, big-endian), then a zlib stream of sorted, front-coded entries (`KanjiReadingTable` reads it). Commit it.
