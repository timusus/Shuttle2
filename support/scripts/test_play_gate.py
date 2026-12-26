#!/usr/bin/env python3
"""Offline checks for play_gate.py and play_vitals.py: run `python3 test_play_gate.py`. No network."""
import contextlib
import io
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


def listed(state, code="26120101"):
    return {"activeArtifacts": [{"versionCode": int(code)}],
            "releaseLifecycleState": f"RELEASE_LIFECYCLE_STATE_{state}"}


class ReviewTest(unittest.TestCase):
    CODES = {"26120101"}

    def review(self, *states):
        return play_gate.review_of([listed(s) for s in states], self.CODES)

    def test_published_only(self):
        self.assertEqual(self.review("PUBLISHED"), "PUBLISHED")

    def test_unpublished_change_wins_in_either_order_and_is_not_due(self):
        for state in play_gate.UNPUBLISHED:
            self.assertEqual(self.review("PUBLISHED", state), state)
            self.assertEqual(self.review(state, "PUBLISHED"), state)
            status, reasons = play_gate.evaluate(0.2, None, NOW, GOOD, GOOD, state)
            self.assertEqual(status, "blocked")
            self.assertIn(play_gate.UNPUBLISHED[state], reasons[0])

    def test_unreadable_is_unknown(self):
        other = play_gate.review_of([listed("PUBLISHED", "26110101")], self.CODES)
        for review in (self.review(), self.review("PUBLISHED", "SOMETHING_NEW"), self.review("UNSPECIFIED"), other):
            self.assertIsNone(review)
            self.assertEqual(play_gate.evaluate(0.2, None, NOW, GOOD, GOOD, review)[0], "unknown")


class StateTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        patch = mock.patch.object(play_gate, "STATE", Path(tmp.name) / "s.json")
        patch.start()
        self.addCleanup(patch.stop)

    def started(self, review, now, fraction=0.2):
        return play_gate.step_started("26120101", fraction, review, now)

    def test_held_time_does_not_count(self):
        play_gate.record("26120101", 0.2, hours_ago(99))
        self.assertIsNone(self.started("IN_REVIEW", hours_ago(60)))
        self.assertEqual(self.started("PUBLISHED", hours_ago(3)), hours_ago(3))
        self.assertEqual(self.started("PUBLISHED", NOW), hours_ago(3))

    def test_a_new_step_or_a_held_change_restarts_the_wait(self):
        self.started("PUBLISHED", hours_ago(90))
        self.assertEqual(self.started("PUBLISHED", hours_ago(50), 0.5), hours_ago(50))
        self.assertIsNone(self.started("NOT_APPROVED", hours_ago(40), 0.5))
        self.assertEqual(self.started("PUBLISHED", hours_ago(2), 0.5), hours_ago(2))
        play_gate.record("26120101", 0.5, hours_ago(1))
        self.assertEqual(self.started("PUBLISHED", NOW, 0.5), NOW)

    def test_unreadable_keeps_what_was_seen(self):
        self.started("PUBLISHED", hours_ago(9))
        self.assertIsNone(self.started(None, hours_ago(5)))
        self.assertEqual(self.started("PUBLISHED", NOW), hours_ago(9))


class CheckTest(unittest.TestCase):
    """check() end to end on canned replies."""

    @contextlib.contextmanager
    def canned(self, listed_reply, release=None):
        """Yields check()'s output; `release` is the edit's, which a test may change between runs."""
        release = {"status": "inProgress"} if release is None else release

        def call(token, method, url, body=None):
            if url.endswith("/tracks/production/releases"):
                if isinstance(listed_reply, BaseException):
                    raise listed_reply
                return {"releases": listed_reply}
            if method == "GET":
                return {"releases": [{"userFraction": 0.2, "versionCodes": ["26120101"], **release}]}
            return {"id": "e1"}

        google = {name: mock.MagicMock() for name in (
            "google", "google.auth", "google.auth.transport", "google.auth.transport.requests", "google.oauth2")}
        out = io.StringIO()
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(sys.modules, google), \
                mock.patch.object(play_gate, "STATE", Path(tmp) / "s.json"), \
                mock.patch.object(play_vitals, "service_account_info", return_value={}), \
                mock.patch.object(play_vitals, "rates_by_code",
                                  return_value={"crash": {"26120101": 0.002}, "anr": {"26120101": 0.001}}), \
                mock.patch("play_rollout.call", call), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            play_gate.record("26120101", 0.2, datetime.now(timezone.utc) - timedelta(days=9))
            yield out

    def age_live_at(self):
        state = play_gate.load_state()["26120101"]
        state["live_at"] = (datetime.now(timezone.utc) - timedelta(hours=49)).isoformat()
        play_gate.save_state({"26120101": state})

    def run_check(self, listed_reply):
        with self.canned(listed_reply) as out:
            first = play_gate.check()
            second = None
            if first == 1 and listed_reply == [listed("PUBLISHED")]:
                self.age_live_at()
                second = play_gate.check()
        return first, second, out.getvalue()

    def test_a_seen_halt_restarts_the_wait_on_resume(self):
        release = {"status": "inProgress"}
        with self.canned([listed("PUBLISHED")], release):
            play_gate.check()
            self.age_live_at()
            release["status"] = "halted"
            self.assertEqual(play_gate.check(), 1)
            release["status"] = "inProgress"
            self.assertEqual(play_gate.check(), 1)

    def test_published_waits_from_first_sight_then_is_due(self):
        self.assertEqual(self.run_check([listed("PUBLISHED")])[:2], (1, 0))

    def test_unpublished_is_not_due(self):
        for state in play_gate.UNPUBLISHED:
            code, _, out = self.run_check([listed("PUBLISHED"), listed(state)])
            self.assertEqual(code, 1)
            self.assertIn(play_gate.UNPUBLISHED[state], out)

    def test_unreadable_is_unknown(self):
        import play_rollout
        for reply in ([], [listed("SOMETHING_NEW")], play_rollout.PlayError("error: HTTP 429", 429)):
            self.assertEqual(self.run_check(reply)[0], 2)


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
