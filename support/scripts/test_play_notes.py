#!/usr/bin/env python3
"""Offline fixture checks for play_notes.py: run `python3 test_play_notes.py`. No network, no credentials."""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import play_notes  # noqa: E402

ENTRY = {
    "versionName": "2026.12.20",
    "features": ["Tap the artist name to open it (thanks to someone)", "Classical music shows its composer. " + "x" * 300],
    "improvements": ["Faster search"],
    "fixes": ["Fixed a crash on startup"],
}


class SelectNotesTest(unittest.TestCase):
    def test_never_exceeds_cap(self):
        entry = {"features": [f"Feature number {i} does something useful for you" for i in range(50)]}
        text = play_notes.select_notes(entry)
        self.assertLessEqual(len(text), 500)
        self.assertGreater(len(text.splitlines()), 5)

    def test_features_come_first_and_credits_drop(self):
        lines = play_notes.select_notes(ENTRY).splitlines()
        self.assertEqual(lines[0], "- Tap the artist name to open it")
        self.assertEqual(lines[-1], "- Fixed a crash on startup")

    def test_long_item_cut_to_first_sentence(self):
        self.assertIn("- Classical music shows its composer.", play_notes.select_notes(ENTRY).splitlines())

    def test_skips_a_line_that_does_not_fit_but_keeps_shorter_later_ones(self):
        entry = {"features": ["a" * 300, "b" * 300, "short one"]}
        self.assertEqual(play_notes.select_notes(entry, 320).splitlines()[-1], "- short one")

    def test_single_oversized_line_is_truncated(self):
        text = play_notes.select_notes({"features": ["word " * 200]}, 100)
        self.assertLessEqual(len(text), 100)
        self.assertTrue(text.endswith("…"))

    def test_empty_entry(self):
        self.assertEqual(play_notes.select_notes({}), "")


class LookupTest(unittest.TestCase):
    def test_version_name(self):
        self.assertEqual(play_notes.version_name(26122002), "2026.12.20")
        self.assertIsNone(play_notes.version_name("abc"))

    def test_notes_for_code_reads_the_days_entry(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "changelog.json")
            with open(path, "w") as f:
                json.dump([ENTRY], f)
            self.assertIn("Faster search", play_notes.notes_for_code(26122002, path))
            self.assertIsNone(play_notes.notes_for_code(26010101, path))


class WithNotesTest(unittest.TestCase):
    def test_sets_notes_only_on_the_release_serving_the_code(self):
        releases = [{"versionCodes": ["50"], "status": "completed"}, {"versionCodes": ["40"], "status": "completed"}]
        new, changed = play_notes.with_notes(releases, 50, "hi")
        self.assertTrue(changed)
        self.assertEqual(new[0]["releaseNotes"], [{"language": "en-US", "text": "hi"}])
        self.assertNotIn("releaseNotes", new[1])
        self.assertNotIn("releaseNotes", releases[0])

    def test_unchanged_when_already_set(self):
        releases = [{"versionCodes": ["50"], "releaseNotes": play_notes.release_notes("hi")}]
        self.assertFalse(play_notes.with_notes(releases, 50, "hi")[1])


if __name__ == "__main__":
    unittest.main()
