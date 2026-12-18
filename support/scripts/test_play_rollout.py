#!/usr/bin/env python3
"""Offline fixture checks for play_rollout.py: run `python3 test_play_rollout.py`. No network, no credentials."""
import contextlib
import http.client
import io
import os
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import play_rollout  # noqa: E402

STAGED = {"versionCodes": ["42"], "status": "inProgress", "userFraction": 0.05}
COMPLETED = {"versionCodes": ["40"], "status": "completed"}
HALTED = {"versionCodes": ["42"], "status": "halted", "userFraction": 0.05}


class TransformTest(unittest.TestCase):
    def test_fraction_raises_staged_release(self):
        after = play_rollout.transform([STAGED, COMPLETED], "fraction", 0.2)
        self.assertEqual(after[0]["userFraction"], 0.2)
        self.assertEqual(after[1], COMPLETED)

    def test_halt_keeps_fraction(self):
        after = play_rollout.transform([STAGED], "halt")
        self.assertEqual(after, [HALTED])

    def test_complete_keeps_one_completed_release(self):
        after = play_rollout.transform([STAGED, COMPLETED], "complete")
        self.assertEqual([r["status"] for r in after], ["completed"])
        self.assertNotIn("userFraction", after[0])

    def test_fraction_not_above_current_is_refused(self):
        with self.assertRaises(play_rollout.Refusal):
            play_rollout.transform([STAGED], "fraction", 0.05)

    def test_no_staged_release_is_refused(self):
        with self.assertRaisesRegex(play_rollout.Refusal, "no staged release"):
            play_rollout.transform([COMPLETED], "halt")


class SameStateTest(unittest.TestCase):
    def test_matches_when_fraction_and_status_agree(self):
        self.assertTrue(play_rollout.same_state([HALTED, COMPLETED], [COMPLETED, dict(HALTED)]))

    def test_matches_across_float_spelling(self):
        self.assertTrue(play_rollout.same_state([STAGED], [{**STAGED, "userFraction": 0.050000000001}]))

    def test_mismatch_when_play_still_shows_the_old_status(self):
        # Managed Publishing holds the committed halt as "ready to publish": Play still reports inProgress.
        self.assertFalse(play_rollout.same_state([HALTED], [{**HALTED, "status": "inProgress", "userFraction": 0.2}]))

    def test_mismatch_when_fraction_differs(self):
        self.assertFalse(play_rollout.same_state([STAGED], [{**STAGED, "userFraction": 0.1}]))

    def test_mismatch_when_completed_release_is_missing(self):
        self.assertFalse(play_rollout.same_state([COMPLETED, STAGED], [STAGED]))


class CommitEditTest(unittest.TestCase):
    NOT_SENT = play_rollout.PlayError("error: HTTP 400 Please set the query parameter changesNotSentForReview", 400)

    def commit(self, *results):
        with mock.patch.object(play_rollout, "call", side_effect=results) as call, \
                contextlib.redirect_stdout(io.StringIO()):
            try:
                return play_rollout.commit_edit("t", "b", "e"), [c.args[2] for c in call.call_args_list]
            except play_rollout.PlayError as e:
                return e, [c.args[2] for c in call.call_args_list]

    def test_not_sent_400_retries_with_the_parameter(self):
        self.assertEqual(self.commit(self.NOT_SENT, {}),
                         (False, ["b/edits/e:commit", "b/edits/e:commit?changesNotSentForReview=true"]))

    def test_plain_commit_is_sent(self):
        self.assertEqual(self.commit({}), (True, ["b/edits/e:commit"]))

    def test_other_errors_are_raised_without_a_retry(self):
        for error in (play_rollout.PlayError("error: HTTP 400 bad", 400),
                      play_rollout.PlayError("error: changesNotSentForReview", 503)):
            self.assertEqual(self.commit(error), (error, ["b/edits/e:commit"]))

    def test_exit_code_differs_from_the_other_outcomes(self):
        self.assertNotIn(play_rollout.NOT_SENT_EXIT, (0, 1, 2, 3, 4))


class TruncatedResponse:
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def read(self):
        raise http.client.IncompleteRead(b"")


class CallTest(unittest.TestCase):
    def test_truncated_body_is_a_clean_error_without_status(self):
        with mock.patch("urllib.request.urlopen", return_value=TruncatedResponse()):
            with self.assertRaises(play_rollout.PlayError) as ctx:
                play_rollout.call("t", "GET", "https://example.test/applications/p/edits/e1")
        self.assertIsNone(ctx.exception.status)


if __name__ == "__main__":
    unittest.main()
