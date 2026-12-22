#!/usr/bin/env python3
"""Offline fixture checks for play_promote.py: run `python3 test_play_promote.py`. No network, no credentials."""
import contextlib
import http.client
import io
import json
import os
import sys
import types
import unittest
import urllib.error
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import play_promote  # noqa: E402
from play_rollout import Refusal  # noqa: E402

NOTES = [{"language": "en-US", "text": "notes"}]
INTERNAL = [{"versionCodes": ["50"], "status": "completed", "releaseNotes": NOTES}]
SRC = INTERNAL[0]
OLD_STAGED = {"versionCodes": ["42"], "status": "inProgress", "userFraction": 0.05}
OLD_HALTED = {"versionCodes": ["42"], "status": "halted", "userFraction": 0.05}
COMPLETED = {"versionCodes": ["40"], "status": "completed"}


class SourceReleaseTest(unittest.TestCase):
    def test_given_code_found_keeps_notes(self):
        self.assertEqual(play_promote.source_release(INTERNAL, 50)["releaseNotes"], NOTES)

    def test_missing_code_is_refused(self):
        with self.assertRaises(Refusal):
            play_promote.source_release(INTERNAL, 51)

    def test_empty_internal_is_refused(self):
        with self.assertRaises(Refusal):
            play_promote.source_release([], None)

    def test_default_is_highest_completed(self):
        internal = INTERNAL + [{"versionCodes": ["49"], "status": "completed"}, {"versionCodes": ["60"], "status": "draft"}]
        self.assertEqual(play_promote.source_release(internal, None)["versionCodes"], ["50"])


class AttachNotesTest(unittest.TestCase):
    def test_changelog_notes_fill_in_when_internal_has_none(self):
        src = play_promote.attach_notes({"versionCodes": ["50"], "status": "completed"}, "- Faster search")
        for track in ("alpha", "beta", "production"):
            body = play_promote.target_release(src, track, 0.05)
            self.assertEqual(body["releaseNotes"], [{"language": "en-US", "text": "- Faster search"}])

    def test_internal_notes_win(self):
        self.assertEqual(play_promote.attach_notes(SRC, "other")["releaseNotes"], NOTES)

    def test_no_notes_leaves_the_body_without_them(self):
        src = play_promote.attach_notes({"versionCodes": ["50"], "status": "completed"}, None)
        self.assertNotIn("releaseNotes", play_promote.target_release(src, "alpha", 1))


class PlanTrackTest(unittest.TestCase):
    def test_supersedes_in_progress_and_keeps_completed(self):
        out = play_promote.plan_track([OLD_STAGED, COMPLETED], "production", SRC, 0.05, "supersede")
        self.assertEqual([(r["versionCodes"], r["status"]) for r in out],
                         [(["50"], "inProgress"), (["40"], "completed")])
        self.assertEqual(out[0]["userFraction"], 0.05)
        self.assertEqual(out[0]["releaseNotes"], NOTES)
        self.assertEqual(play_promote.superseded([OLD_STAGED, COMPLETED], out), ["42"])

    def test_supersedes_halted(self):
        out = play_promote.plan_track([OLD_HALTED, COMPLETED], "production", SRC, 0.05, "supersede")
        self.assertEqual([r["versionCodes"] for r in out], [["50"], ["40"]])
        self.assertEqual(play_promote.superseded([OLD_HALTED, COMPLETED], out), ["42"])

    def test_staged_release_without_a_choice_is_refused(self):
        with self.assertRaisesRegex(Refusal, r"42 inProgress 5%.*--previous complete"):
            play_promote.plan_track([OLD_STAGED, COMPLETED], "production", SRC, 0.05)
        with self.assertRaises(Refusal):
            play_promote.plan_track([OLD_STAGED, COMPLETED], "production", SRC, 1)

    def test_complete_makes_the_old_release_the_completed_one(self):
        out = play_promote.plan_track([OLD_STAGED, COMPLETED], "production", SRC, 0.05, "complete")
        self.assertEqual([(r["versionCodes"], r["status"], r.get("userFraction")) for r in out],
                         [(["50"], "inProgress", 0.05), (["42"], "completed", None)])
        self.assertEqual(play_promote.superseded([OLD_STAGED, COMPLETED], out), [])

    def test_complete_with_a_halted_previous_is_refused(self):
        with self.assertRaisesRegex(Refusal, "Play Console"):
            play_promote.plan_track([OLD_HALTED, COMPLETED], "production", SRC, 0.05, "complete")

    def test_full_rollout_over_a_staged_release_keeps_only_the_new_one(self):
        out = play_promote.plan_track([OLD_STAGED, COMPLETED], "production", SRC, 1, "complete")
        self.assertEqual([r["versionCodes"] for r in out], [["50"]])

    def test_staged_release_on_alpha_needs_no_choice(self):
        out = play_promote.plan_track([OLD_STAGED], "alpha", SRC, 0.05)
        self.assertEqual([r["versionCodes"] for r in out], [["50"]])

    def test_empty_track_gets_only_the_new_release(self):
        out = play_promote.plan_track([], "production", SRC, 0.05)
        self.assertEqual(len(out), 1)
        self.assertEqual(play_promote.superseded([], out), [])

    def test_alpha_is_completed_and_replaces_the_old_one(self):
        out = play_promote.plan_track([COMPLETED], "alpha", SRC, 0.05)
        self.assertEqual([(r["versionCodes"], r["status"]) for r in out], [(["50"], "completed")])
        self.assertNotIn("userFraction", out[0])

    def test_version_already_present_changes_nothing(self):
        for status in ("inProgress", "completed", "draft"):
            current = [{"versionCodes": ["50"], "status": status}, COMPLETED]
            self.assertEqual(play_promote.plan_track(current, "production", SRC, 0.05), current)

    def test_halted_release_of_this_code_is_refused(self):
        current = [{"versionCodes": ["50"], "status": "halted", "userFraction": 0.05}, COMPLETED]
        with self.assertRaises(Refusal):
            play_promote.plan_track(current, "production", SRC, 0.05)

    def test_unexpressible_states_are_refused(self):
        with self.assertRaises(Refusal):
            play_promote.plan_track([{"versionCodes": ["41"], "status": "draft"}], "production", SRC, 0.05)
        with self.assertRaises(Refusal):
            play_promote.plan_track([COMPLETED, {"versionCodes": ["39"], "status": "completed"}], "production", SRC, 0.05)


class FakePlay:
    """Stands in for urlopen: tracks by name, and a scripted result for the commit call."""

    def __init__(self, tracks, commit=None):
        self.tracks = tracks
        self.commit = commit
        self.staged = {}
        self.calls = []

    def __call__(self, req, timeout=None):
        url, method = req.full_url, req.get_method()
        self.calls.append((method, url.split("/applications/")[1]))
        body = {}
        if url.endswith("?changesNotSentForReview=true"):
            self.tracks.update(self.staged)
        elif url.endswith(":commit"):
            if isinstance(self.commit, BaseException):
                raise self.commit
            if self.commit == "truncated":
                return TruncatedBody()
            self.tracks.update(self.staged)
        elif method == "POST":
            body = {"id": "e1"}
        elif method == "PUT":
            self.staged[url.rsplit("/", 1)[1]] = json.loads(req.data)["releases"]
        elif method == "GET":
            body = {"releases": self.tracks.get(url.rsplit("/", 1)[1], [])}
        return io.BytesIO(json.dumps(body).encode())


def http_error(code, body=b"nope"):
    return urllib.error.HTTPError("u", code, "x", {}, io.BytesIO(body))


NOT_SENT_BODY = (b'{"error": {"code": 400, "message": "Changes cannot be sent for review automatically. Please set '
                 b'the query parameter changesNotSentForReview to true."}}')


class TruncatedBody:
    """A 200 whose body is cut off mid-read, as a dropped connection leaves it."""

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def read(self):
        raise http.client.IncompleteRead(b"")


class ShadowedTestersTest(unittest.TestCase):
    def test_older_live_testing_build_is_shadowed(self):
        testing = {"beta": [COMPLETED, {"versionCodes": ["45"], "status": "inProgress"}], "alpha": []}
        self.assertEqual(play_promote.shadowed_testers(50, testing), [("beta", 45)])

    def test_same_or_newer_testing_build_is_not_shadowed(self):
        testing = {"beta": [{"versionCodes": ["50"], "status": "completed"}],
                   "alpha": [{"versionCodes": ["60"], "status": "completed"}]}
        self.assertEqual(play_promote.shadowed_testers(50, testing), [])

    def test_halted_testing_build_does_not_count(self):
        testing = {"beta": [{"versionCodes": ["60"], "status": "halted"}, COMPLETED]}
        self.assertEqual(play_promote.shadowed_testers(50, testing), [("beta", 40)])


class MainTest(unittest.TestCase):
    def run_main(self, fake, *args, creds=True):
        env = {"PLAY_CREDENTIALS_FILE": "/fake"} if creds else {}
        google = types.ModuleType("google")
        auth = types.ModuleType("google.auth")
        transport = types.ModuleType("google.auth.transport")
        requests_mod = types.ModuleType("google.auth.transport.requests")
        requests_mod.Request = lambda: None
        oauth = types.ModuleType("google.oauth2")
        sa = types.ModuleType("google.oauth2.service_account")
        sa.Credentials = mock.Mock()
        sa.Credentials.from_service_account_file.return_value = mock.Mock(token="t")
        oauth.service_account = sa
        mods = {"google": google, "google.auth": auth, "google.auth.transport": transport,
                "google.auth.transport.requests": requests_mod, "google.oauth2": oauth,
                "google.oauth2.service_account": sa}
        argv = ["play_promote.py", "--package", "p", "--tracks", "production,alpha", *args]
        out, err = io.StringIO(), io.StringIO()
        with mock.patch.dict(os.environ, env, clear=True), mock.patch.dict(sys.modules, mods), \
                mock.patch.object(sys, "argv", argv), mock.patch("urllib.request.urlopen", fake), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                play_promote.main()
                code = 0
            except SystemExit as e:
                code = e.code if isinstance(e.code, int) else 1
                if isinstance(e.code, str):
                    print(e.code, file=sys.stderr)
        return code, out.getvalue(), err.getvalue()

    def fresh(self, commit=None):
        return FakePlay({"internal": [dict(SRC)], "production": [dict(COMPLETED)], "alpha": [dict(COMPLETED)]}, commit)

    def deleted(self, fake):
        return ("DELETE", "p/edits/e1") in fake.calls

    def test_production_over_older_beta_is_refused(self):
        fake = self.fresh()
        fake.tracks["beta"] = [dict(COMPLETED)]
        code, _, err = self.run_main(fake)
        self.assertEqual(code, 1)
        self.assertIn("would replace beta (newest 40)", err)
        self.assertEqual(self.commits(fake), [])

    def test_over_testers_promotes_with_a_warning(self):
        fake = self.fresh()
        fake.tracks["beta"] = [dict(COMPLETED)]
        code, out, _ = self.run_main(fake, "--over-testers")
        self.assertEqual(code, 0)
        self.assertIn("warning: production 50 replaces beta (newest 40)", out)
        self.assertEqual(fake.tracks["production"][0]["versionCodes"], ["50"])

    def test_4xx_commit_is_a_definite_rejection(self):
        fake = self.fresh(http_error(400))
        code, _, err = self.run_main(fake)
        self.assertEqual(code, 1)
        self.assertIn("nothing was promoted", err)
        self.assertTrue(self.deleted(fake))

    def commits(self, fake):
        return [u for _, u in fake.calls if ":commit" in u]

    def test_cannot_be_sent_for_review_is_committed_unsent_with_exit_5(self):
        fake = self.fresh(http_error(400, NOT_SENT_BODY))
        code, out, _ = self.run_main(fake)
        self.assertEqual(code, 5)
        self.assertIn("not sent for review: send it from Play Console > Publishing overview", out)
        self.assertEqual(self.commits(fake), ["p/edits/e1:commit", "p/edits/e1:commit?changesNotSentForReview=true"])
        self.assertFalse(self.deleted(fake))
        self.assertEqual(fake.tracks["alpha"][0]["versionCodes"], ["50"])

    def test_other_400_is_not_retried(self):
        fake = self.fresh(http_error(400))
        self.assertEqual(self.run_main(fake)[0], 1)
        self.assertEqual(len(self.commits(fake)), 1)

    def test_5xx_commit_is_unknown_exit_4(self):
        fake = self.fresh(http_error(503))
        code, _, err = self.run_main(fake)
        self.assertEqual(code, 4)
        self.assertIn("outcome unknown", err)
        self.assertFalse(self.deleted(fake))

    def test_timeout_commit_is_unknown_exit_4(self):
        code, _, err = self.run_main(self.fresh(TimeoutError("timed out")))
        self.assertEqual(code, 4)
        self.assertNotIn("Traceback", err)

    def test_truncated_commit_response_is_unknown_exit_4(self):
        fake = self.fresh("truncated")
        code, _, err = self.run_main(fake)
        self.assertEqual(code, 4)
        self.assertIn("outcome unknown", err)
        self.assertNotIn("Traceback", err)
        self.assertFalse(self.deleted(fake))

    def test_url_error_commit_is_unknown_exit_4(self):
        code, _, _ = self.run_main(self.fresh(urllib.error.URLError("down")))
        self.assertEqual(code, 4)

    def test_rerun_after_exit_4_promotes_again(self):
        fake = self.fresh(http_error(503))
        self.assertEqual(self.run_main(fake)[0], 4)
        fake.commit = None
        code, out, _ = self.run_main(fake)
        self.assertEqual(code, 0)
        self.assertIn("committed", out)

    def test_rerun_when_the_commit_landed_changes_nothing(self):
        fake = self.fresh()
        self.assertEqual(self.run_main(fake)[0], 0)
        fake.calls.clear()
        code, out, _ = self.run_main(fake)
        self.assertEqual(code, 0)
        self.assertIn("already promoted", out)
        self.assertFalse(any(m == "PUT" for m, _ in fake.calls))

    def test_dry_run_without_a_version_code_needs_credentials(self):
        code, _, err = self.run_main(self.fresh(), "--dry-run", creds=False)
        self.assertEqual(code, 1)
        self.assertIn("PLAY_CREDENTIALS_FILE", err)

    def test_dry_run_without_credentials_prints_the_offline_plan(self):
        fake = self.fresh()
        code, out, _ = self.run_main(fake, "--version-code", "60", "--dry-run", creds=False)
        self.assertEqual(code, 0)
        self.assertIn("offline plan", out)
        self.assertEqual(fake.calls, [])

    def test_dry_run_deletes_the_edit_and_commits_nothing(self):
        fake = self.fresh()
        code, out, _ = self.run_main(fake, "--dry-run")
        self.assertEqual(code, 0)
        self.assertIn("dry run: edit deleted unsent", out)
        self.assertTrue(self.deleted(fake))
        self.assertEqual(self.commits(fake), [])
        self.assertFalse(any(m == "PUT" for m, _ in fake.calls))

    def staged_fake(self):
        fake = self.fresh()
        fake.tracks["production"] = [dict(OLD_STAGED), dict(COMPLETED)]
        return fake

    def test_staged_production_without_a_choice_refuses_in_every_mode(self):
        for mode in ([], ["--dry-run"], ["--verify-only"]):
            fake = self.staged_fake()
            code, _, err = self.run_main(fake, *mode)
            self.assertEqual(code, 1, mode)
            self.assertIn("--previous complete|supersede", err)
            self.assertFalse(any(m == "PUT" or u.endswith(":commit") for m, u in fake.calls))

    def test_previous_complete_commits_both_releases_in_one_edit(self):
        fake = self.staged_fake()
        code, _, _ = self.run_main(fake, "--previous", "complete")
        self.assertEqual(code, 0)
        self.assertEqual(sum(1 for _, u in fake.calls if u.endswith(":commit")), 1)
        self.assertEqual([(r["versionCodes"], r["status"]) for r in fake.tracks["production"]],
                         [(["50"], "inProgress"), (["42"], "completed")])

    def test_previous_supersede_drops_the_old_release(self):
        fake = self.staged_fake()
        code, out, _ = self.run_main(fake, "--previous", "supersede")
        self.assertEqual(code, 0)
        self.assertIn("superseding production release 42", out)
        self.assertEqual([r["versionCodes"] for r in fake.tracks["production"]], [["50"], ["40"]])

    def test_rerun_after_promote_needs_no_choice(self):
        fake = self.staged_fake()
        self.assertEqual(self.run_main(fake, "--previous", "complete")[0], 0)
        code, out, _ = self.run_main(fake)
        self.assertEqual(code, 0)
        self.assertIn("already promoted", out)

    def test_previous_complete_with_halted_previous_refuses(self):
        fake = self.fresh()
        fake.tracks["production"] = [dict(OLD_HALTED), dict(COMPLETED)]
        code, _, err = self.run_main(fake, "--previous", "complete")
        self.assertEqual(code, 1)
        self.assertIn("Play Console", err)

    def test_halted_production_stops_without_committing(self):
        fake = self.fresh()
        fake.tracks["production"] = [{"versionCodes": ["50"], "status": "halted", "userFraction": 0.05}]
        code, _, err = self.run_main(fake)
        self.assertEqual(code, 1)
        self.assertIn("halted", err)
        self.assertFalse(any(m in ("PUT",) or u.endswith(":commit") for m, u in fake.calls))


if __name__ == "__main__":
    unittest.main()
