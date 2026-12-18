#!/usr/bin/env python3
"""Offline checks for play_gate.py and play_vitals.py: run `python3 test_play_gate.py`. No network."""
import os
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import play_gate  # noqa: E402
import play_vitals  # noqa: E402

NOW = datetime(2026, 12, 20, 12, tzinfo=timezone.utc)
GOOD = (0.002, 0.001)


def hours_ago(h):
    return NOW - timedelta(hours=h)


class EvaluateTest(unittest.TestCase):
    def test_due_after_dwell_with_healthy_rates(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(25), NOW, GOOD, GOOD)[0], "due")

    def test_dwell_per_step(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(23), NOW, GOOD, GOOD)[0], "blocked")
        self.assertEqual(play_gate.evaluate(0.2, hours_ago(47), NOW, GOOD, GOOD)[0], "blocked")
        self.assertEqual(play_gate.evaluate(0.2, hours_ago(49), NOW, GOOD, GOOD)[0], "due")
        self.assertEqual(play_gate.evaluate(0.5, hours_ago(49), NOW, GOOD, GOOD)[1], ["next: complete"])

    def test_crash_and_anr_ceilings(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.0109, 0.001), None)[0], "blocked")
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.002, 0.0047), None)[0], "blocked")
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.0108, 0.0046), None)[0], "due")

    def test_crash_not_more_than_0_3_points_worse_than_previous(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.0065, 0.0), (0.0030, 0.0))[0], "blocked")
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.0058, 0.0), (0.0030, 0.0))[0], "due")

    def test_no_previous_data_skips_the_comparison(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(30), NOW, (0.008, 0.0), (None, None))[0], "due")

    def test_no_vitals_is_unknown_not_due(self):
        status, reasons = play_gate.evaluate(0.05, hours_ago(30), NOW, (None, None), GOOD)
        self.assertEqual(status, "unknown")
        self.assertIn("no data", reasons[0])

    def test_blocked_beats_unknown(self):
        self.assertEqual(play_gate.evaluate(0.05, hours_ago(1), NOW, (None, None), GOOD)[0], "blocked")

    def test_unknown_dwell_start(self):
        self.assertEqual(play_gate.evaluate(0.2, None, NOW, GOOD, GOOD)[0], "unknown")

    def test_fraction_with_no_step_is_unknown(self):
        self.assertEqual(play_gate.evaluate(0.3, hours_ago(99), NOW, GOOD, GOOD)[0], "unknown")


class StateTest(unittest.TestCase):
    def test_record_then_step_started(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(play_gate, "STATE", Path(tmp) / "s.json"):
            play_gate.record("26120101", 0.2, NOW)
            self.assertEqual(play_gate.step_started("26120101", 0.2), NOW)
            self.assertIsNone(play_gate.step_started("26120101", 0.5))

    def test_only_the_first_step_falls_back_to_the_tag(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(play_gate, "STATE", Path(tmp) / "s.json"):
            self.assertIsNone(play_gate.step_started("26120101", 0.2))


class VitalsTest(unittest.TestCase):
    def test_latest_by_code_takes_the_newest_day(self):
        def row(code, day, value):
            return {"dimensions": [{"dimension": "versionCode", "stringValue": code}],
                    "metrics": [{"metric": "m", "decimalValue": {"value": value}}],
                    "startTime": {"year": 2026, "month": 12, "day": day}}

        rows = [row("1", 3, "0.5"), row("1", 4, "0.25"), row("2", 1, "0.1")]
        self.assertEqual(play_vitals.latest_by_code(rows, "m"), {"1": 0.25, "2": 0.1})

    def test_pct(self):
        self.assertEqual(play_vitals.pct(0.0123), "1.23%")
        self.assertEqual(play_vitals.pct(None), "n/a")


if __name__ == "__main__":
    unittest.main()
