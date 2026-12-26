#!/usr/bin/env python3
"""Offline fixture checks for play_status.py: run `python3 test_play_status.py`. No network, no credentials."""
import os
import sys
import unittest
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import play_status  # noqa: E402

NOW = datetime(2026, 12, 20, 12, tzinfo=timezone.utc)


def rel(code, state, name=None):
    r = {"activeArtifacts": [{"versionCode": code}], "releaseLifecycleState": state}
    if name:
        r["releaseName"] = name
    return r


class TrackRowsTest(unittest.TestCase):
    def test_live_and_in_review(self):
        releases = [rel(26122001, "PUBLISHED", "2026.12.20"), rel(26122002, "IN_REVIEW")]
        edits = {"26122001": {"status": "inProgress", "userFraction": 0.05}}
        tags = {"26122002": NOW - timedelta(hours=10)}
        rows, attention = play_status.track_rows("production", releases, edits, tags, NOW)
        self.assertEqual([r["version_code"] for r in rows], ["26122001", "26122002"])
        self.assertTrue(rows[0]["live"])
        self.assertEqual(rows[0]["user_fraction"], 0.05)
        self.assertEqual(rows[1]["review"], "in review 10h since tag")
        self.assertEqual(attention, [])

    def test_review_over_48h_is_flagged(self):
        tags = {"26122002": NOW - timedelta(hours=49)}
        _, attention = play_status.track_rows("beta", [rel(26122002, "IN_REVIEW")], {}, tags, NOW)
        self.assertEqual(len(attention), 1)
        self.assertIn("in review over 48h", attention[0])

    def test_rejected_and_not_sent_are_flagged(self):
        for state, text in (("NOT_APPROVED", "rejected"), ("NOT_SENT_FOR_REVIEW", "not sent for review")):
            rows, attention = play_status.track_rows("alpha", [rel(5, state)], {}, {}, NOW)
            self.assertIn(text, rows[0]["review"])
            self.assertEqual(len(attention), 1)

    def test_prefixed_state_and_older_pending_release_ignored(self):
        releases = [rel(9, "RELEASE_LIFECYCLE_STATE_PUBLISHED"), rel(3, "NOT_APPROVED")]
        rows, attention = play_status.track_rows("internal", releases, {}, {}, NOW)
        self.assertEqual([r["version_code"] for r in rows], ["9"])
        self.assertEqual(attention, [])

    def test_unpublished_change_to_the_live_code(self):
        tags = {"26122001": NOW - timedelta(days=9)}
        edits = ({"status": "inProgress", "userFraction": 0.2}, {"status": "completed"},
                 {"status": "halted", "userFraction": 0.05})
        for state in ("IN_REVIEW", "APPROVED_NOT_PUBLISHED", "NOT_APPROVED", "NOT_SENT_FOR_REVIEW", "UNSPECIFIED"):
            for edit in edits:
                releases = [rel(26122001, state), rel(26122001, "PUBLISHED")]
                rows, attention = play_status.track_rows("production", releases, {"26122001": edit}, tags, NOW)
                self.assertEqual([(r["review_state"], r["live"], r["status"], r["user_fraction"]) for r in rows],
                                 [("PUBLISHED", True, None, None),
                                  (state, False, edit["status"], edit.get("userFraction"))])
                self.assertIsNone(rows[1]["in_review_since"])
                self.assertFalse(any("over 48h" in a for a in attention))

    def test_empty_track(self):
        self.assertEqual(play_status.track_rows("internal", [], {}, {}, NOW), ([], []))

    def test_row_line(self):
        rows, _ = play_status.track_rows("production", [rel(26122001, "PUBLISHED")],
                                         {"26122001": {"status": "inProgress", "userFraction": 0.2}}, {}, NOW)
        self.assertEqual(play_status.row_line(rows[0]), "  production 2026.12.20 (26122001) inProgress 20%: published")


if __name__ == "__main__":
    unittest.main()
