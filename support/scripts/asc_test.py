#!/usr/bin/env python3
"""Tests for the asc CLI's iap and version commands against a fake transport. Run: python3 -I support/scripts/asc_test.py"""
import contextlib
import importlib.machinery
import importlib.util
import io
import os
import tempfile
import types
import unittest

path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "asc")
loader = importlib.machinery.SourceFileLoader("asc", path)
asc = importlib.util.module_from_spec(importlib.util.spec_from_loader("asc", loader))
loader.exec_module(asc)

APP = "app1"
VERSION = {"type": "appStoreVersions", "id": "v1",
           "attributes": {"versionString": "1.0", "appStoreState": "PREPARE_FOR_SUBMISSION", "releaseType": "AFTER_APPROVAL"},
           "relationships": {"build": {"data": {"type": "builds", "id": "b1"}}}}
IAP = {"type": "inAppPurchases", "id": "i1",
       "attributes": {"productId": "pro.lifetime", "state": "READY_TO_SUBMIT", "familySharable": True}}
POINTS = [{"id": "pp1", "attributes": {"customerPrice": "9.99"}}, {"id": "pp2", "attributes": {"customerPrice": "14.99"}}]


class Fake:
    """Canned GET responses keyed by path; every call is recorded."""

    def __init__(self, build_state="VALID"):
        self.calls = []
        self.params = {}
        self.fail_on = None
        self.routes = self.default_routes(build_state)

    def call(self, method, path, params=None, body=None, missing_ok=False):
        self.calls.append((method, path, body))
        self.params[path] = params
        if self.fail_on == (method, path):
            raise SystemExit(1)
        if method != "GET":
            return {"data": {"id": "new1", "attributes": {"state": "WAITING_FOR_REVIEW"}}}
        r = self.routes[path]
        if r is None and not missing_ok:
            raise SystemExit(1)
        return r

    def default_routes(self, build_state):
        return {
            f"/v1/apps/{APP}/reviewSubmissions": {"data": []},
            "/v1/reviewSubmissions/s9/items": {"data": []},
            "/v1/apps": {"data": [{"id": APP, "attributes": {"bundleId": asc.DEFAULT_BUNDLE}}]},
            f"/v1/apps/{APP}/inAppPurchasesV2": {"data": [IAP]},
            "/v2/inAppPurchases/i1/inAppPurchaseLocalizations":
                {"data": [{"id": "l1", "attributes": {"locale": "en-US", "name": "Old", "description": "d"}}]},
            "/v2/inAppPurchases/i1/pricePoints": {"data": POINTS},
            "/v2/inAppPurchases/i1/iapPriceSchedule":
                {"data": {"id": "s1", "relationships": {"baseTerritory": {"data": {"id": "USA"}}}}},
            "/v1/inAppPurchasePriceSchedules/s1/manualPrices": {
                "data": [{"attributes": {"startDate": None}, "relationships": {
                            "territory": {"data": {"id": "USA"}}, "inAppPurchasePricePoint": {"data": {"id": "pp1"}}}},
                         {"attributes": {"startDate": "2999-01-01"}, "relationships": {
                            "territory": {"data": {"id": "USA"}}, "inAppPurchasePricePoint": {"data": {"id": "pp2"}}}}],
                "included": [{"type": "inAppPurchasePricePoints", "id": p["id"], "attributes": p["attributes"]}
                             for p in POINTS]},
            f"/v1/apps/{APP}/appStoreVersions": {
                "data": [VERSION], "included": [{"type": "builds", "id": "b1", "attributes": {
                    "version": "26100601", "processingState": "VALID"}}]},
            "/v1/appStoreVersions/v1/appStoreVersionLocalizations":
                {"data": [{"id": "vl1", "attributes": {"locale": "en-US", "description": "line one\nline two"}}]},
            "/v1/builds": {"data": [{"id": "b2", "attributes": {"processingState": build_state}}]},
        }

    def writes(self):
        return [c for c in self.calls if c[0] != "GET"]


def args(**kw):
    base = dict(app=None, json=False, yes=False, dry_run=False, iap_cmd=None, version_cmd=None)
    base.update(kw)
    return types.SimpleNamespace(**base)


def run(fn, a, fake):
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(io.StringIO()):
        try:
            fn(a, fake)
        except SystemExit:
            return buf.getvalue(), True
    return buf.getvalue(), False


class IapTest(unittest.TestCase):
    def test_list_shows_current_and_scheduled_price(self):
        f = Fake()
        text, failed = run(asc.cmd_iap, args(), f)
        self.assertFalse(failed)
        self.assertIn("pro.lifetime  i1  READY_TO_SUBMIT  familySharable=True", text)
        self.assertIn("price=USD 9.99  then USD 14.99 from 2999-01-01", text)
        self.assertEqual(f.writes(), [])

    def test_set_name_patches_localization(self):
        f = Fake()
        run(asc.cmd_iap, args(iap_cmd="set-name", product_id="pro.lifetime", name="New", description="D", yes=True), f)
        self.assertEqual(f.writes(), [("PATCH", "/v1/inAppPurchaseLocalizations/l1", {"data": {
            "type": "inAppPurchaseLocalizations", "id": "l1", "attributes": {"name": "New", "description": "D"}}})])

    def test_set_name_without_yes_sends_nothing(self):
        f = Fake()
        text, _ = run(asc.cmd_iap, args(iap_cmd="set-name", product_id="pro.lifetime", name="New", description=None), f)
        self.assertEqual(f.writes(), [])
        self.assertIn("not applied", text)

    def test_set_price_posts_schedule_with_matching_point(self):
        f = Fake()
        run(asc.cmd_iap, args(iap_cmd="set-price", product_id="pro.lifetime", price="14.99", yes=True), f)
        (method, path, body), = f.writes()
        self.assertEqual((method, path), ("POST", "/v1/inAppPurchasePriceSchedules"))
        rel = body["data"]["relationships"]
        self.assertEqual(rel["baseTerritory"]["data"]["id"], "USA")
        self.assertEqual(len(rel["manualPrices"]["data"]), 1)
        price = body["included"][0]
        self.assertEqual(price["relationships"]["inAppPurchasePricePoint"]["data"]["id"], "pp2")
        self.assertIsNone(price["attributes"]["startDate"])
        self.assertNotIn("endDate", price["attributes"])

    def test_set_price_refuses_without_matching_point(self):
        f = Fake()
        _, failed = run(asc.cmd_iap, args(iap_cmd="set-price", product_id="pro.lifetime", price="12.34", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])

    def test_set_price_without_yes_sends_nothing(self):
        f = Fake()
        run(asc.cmd_iap, args(iap_cmd="set-price", product_id="pro.lifetime", price="14.99"), f)
        self.assertEqual(f.writes(), [])


class VersionTest(unittest.TestCase):
    def test_show(self):
        text, _ = run(asc.cmd_version, args(), Fake())
        self.assertIn("version: 1.0 (PREPARE_FOR_SUBMISSION)  releaseType=AFTER_APPROVAL  build=26100601", text)
        self.assertIn("17 chars; first line: line one", text)

    def test_set_description_patches_from_file(self):
        f = Fake()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "desc.txt")
            with open(p, "w") as fh:
                fh.write("Hello\nWorld\n")
            run(asc.cmd_version, args(version_cmd="set-description", file=p, yes=True), f)
        self.assertEqual(f.writes(), [("PATCH", "/v1/appStoreVersionLocalizations/vl1", {"data": {
            "type": "appStoreVersionLocalizations", "id": "vl1", "attributes": {"description": "Hello\nWorld"}}})])

    def test_set_build_attaches_valid_build(self):
        f = Fake()
        run(asc.cmd_version, args(version_cmd="set-build", build="26100602", yes=True), f)
        self.assertEqual(f.writes(), [("PATCH", "/v1/appStoreVersions/v1/relationships/build",
                                       {"data": {"type": "builds", "id": "b2"}})])

    def test_set_build_refuses_invalid_build(self):
        f = Fake(build_state="PROCESSING")
        _, failed = run(asc.cmd_version, args(version_cmd="set-build", build="26100602", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])

    def test_set_release_patches_manual(self):
        f = Fake()
        run(asc.cmd_version, args(version_cmd="set-release", release="manual", yes=True), f)
        self.assertEqual(f.writes(), [("PATCH", "/v1/appStoreVersions/v1", {"data": {
            "type": "appStoreVersions", "id": "v1", "attributes": {"releaseType": "MANUAL"}}})])

    def test_writes_without_yes_send_nothing(self):
        f = Fake()
        for a in (args(version_cmd="set-build", build="26100602"), args(version_cmd="set-release", release="manual"),
                  args(version_cmd="submit")):
            run(asc.cmd_version, a, f)
        self.assertEqual(f.writes(), [])

    def test_submit_creates_submission_item_then_submits(self):
        f = Fake()
        text, _ = run(asc.cmd_version, args(version_cmd="submit", yes=True), f)
        self.assertIn("build 26100601", text)
        self.assertIn("purchase pro.lifetime: READY_TO_SUBMIT", text)
        self.assertEqual([(m, p) for m, p, _ in f.writes()], [
            ("POST", "/v1/reviewSubmissions"), ("POST", "/v1/reviewSubmissionItems"),
            ("PATCH", "/v1/reviewSubmissions/new1")])
        item = f.writes()[1][2]["data"]["relationships"]
        self.assertEqual(item["appStoreVersion"]["data"]["id"], "v1")
        self.assertEqual(item["reviewSubmission"]["data"]["id"], "new1")
        self.assertTrue(f.writes()[2][2]["data"]["attributes"]["submitted"])

    def test_submit_dry_run_sends_nothing(self):
        f = Fake()
        text, _ = run(asc.cmd_version, args(version_cmd="submit", dry_run=True), f)
        self.assertEqual(f.writes(), [])
        self.assertIn("dry run", text)


class ReleaseTest(unittest.TestCase):
    def release(self, version="1.0", **kw):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/appStoreVersions"]["data"] = [
            {**VERSION, "id": f"v-{number}", "attributes": {"versionString": number, field: state}}
            for number, field, state in (("1.0", "appVersionState", "PENDING_DEVELOPER_RELEASE"),
                                         ("1.1", "appVersionState", "IN_REVIEW"),
                                         ("0.9", "appVersionState", "READY_FOR_DISTRIBUTION"),
                                         ("0.8", "appStoreState", "READY_FOR_SALE"))]
        text, failed = run(asc.cmd_version, args(version_cmd="release", version=version, **kw), f)
        return text, failed, f.writes()

    def test_releases_the_named_approved_version(self):
        text, failed, writes = self.release(yes=True)
        self.assertFalse(failed)
        self.assertIn("release requested", text)
        [(method, path, body)] = writes
        self.assertEqual((method, path), ("POST", "/v1/appStoreVersionReleaseRequests"))
        self.assertEqual(body["data"]["relationships"]["appStoreVersion"]["data"]["id"], "v-1.0")

    def test_without_yes_sends_nothing(self):
        text, failed, writes = self.release()
        self.assertFalse(failed)
        self.assertIn("not applied", text)
        self.assertEqual(writes, [])

    def test_refuses_a_version_not_approved_or_unknown(self):
        for version in ("1.1", "2.0"):
            with self.subTest(version):
                _, failed, writes = self.release(version, yes=True)
                self.assertTrue(failed)
                self.assertEqual(writes, [])

    def test_already_released_succeeds_and_sends_nothing(self):
        for version in ("0.9", "0.8"):
            with self.subTest(version):
                text, failed, writes = self.release(version, yes=True)
                self.assertFalse(failed)
                self.assertIn("already released", text)
                self.assertEqual(writes, [])


class HardeningTest(unittest.TestCase):
    def test_paginate_follows_next_links(self):
        class Pager:
            def call(self, method, path, params=None, body=None, missing_ok=False):
                if path == "/x":
                    return {"data": [1], "included": ["a"], "links": {"next": asc.API + "/x?page=2"}}
                self.last = (path, params)
                return {"data": [2], "included": ["b"]}
        p = Pager()
        self.assertEqual(asc.paginate(p, "/x", {"limit": "1"}), ([1, 2], ["a", "b"]))
        self.assertEqual(p.last, ("/x?page=2", None))

    def test_format_errors_lists_associated_errors(self):
        errs = [{"title": "The request entity is not valid", "code": "STATE_ERROR.ENTITY_STATE_INVALID",
                 "detail": "This resource cannot be reviewed, please check associated errors",
                 "meta": {"associatedErrors": {"/v1/appStoreVersions/v1": [
                     {"code": "ENTITY_ERROR.ATTRIBUTE.REQUIRED", "detail": "China compliance form is incomplete"},
                     {"code": "ENTITY_ERROR.RELATIONSHIP.REQUIRED", "title": "Encryption answer missing"}]}}}]
        self.assertEqual(asc.format_errors(errs).splitlines(), [
            "The request entity is not valid: This resource cannot be reviewed, please check associated errors",
            "  - ENTITY_ERROR.ATTRIBUTE.REQUIRED: China compliance form is incomplete",
            "  - ENTITY_ERROR.RELATIONSHIP.REQUIRED: Encryption answer missing"])

    def test_format_errors_without_meta(self):
        self.assertEqual(asc.format_errors([{"title": "Forbidden", "detail": "no"}]), "Forbidden: no")

    def test_duplicate_build_number_refused(self):
        f = Fake()
        f.routes["/v1/builds"] = {"data": [{"id": "b2", "attributes": {"processingState": "VALID"}},
                                           {"id": "b3", "attributes": {"processingState": "VALID"}}]}
        _, failed = run(asc.cmd_version, args(version_cmd="set-build", build="26100602", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])

    def test_build_of_another_app_is_ignored(self):
        f = Fake()
        f.routes["/v1/builds"] = {"data": [{"id": "b2", "attributes": {"processingState": "VALID"},
                                            "relationships": {"app": {"data": {"id": "other"}}}}]}
        _, failed = run(asc.cmd_version, args(version_cmd="set-build", build="26100602", yes=True), f)
        self.assertTrue(failed)

    def test_set_build_names_replaced_build(self):
        text, _ = run(asc.cmd_version, args(version_cmd="set-build", build="26100602"), Fake())
        self.assertIn("replacing build 26100601", text)

    def test_submit_reuses_open_submission_and_existing_item(self):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/reviewSubmissions"] = {"data": [{"id": "s9", "attributes": {"state": "READY_FOR_REVIEW"}}]}
        f.routes["/v1/reviewSubmissions/s9/items"] = {"data": [{"relationships": {"appStoreVersion": {"data": {"id": "v1"}}}}]}
        run(asc.cmd_version, args(version_cmd="submit", yes=True), f)
        self.assertEqual([(m, p) for m, p, _ in f.writes()], [("PATCH", "/v1/reviewSubmissions/s9")])
        # Without the include, Apple returns only relationship links and the item would look unattached.
        self.assertEqual(f.params["/v1/reviewSubmissions/s9/items"].get("include"), "appStoreVersion")

    def test_submit_dry_run_plans_reuse(self):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/reviewSubmissions"] = {"data": [{"id": "s9", "attributes": {"state": "READY_FOR_REVIEW"}}]}
        text, _ = run(asc.cmd_version, args(version_cmd="submit", dry_run=True), f)
        self.assertNotIn("POST /v1/reviewSubmissions\n", text)
        self.assertIn("PATCH /v1/reviewSubmissions/s9", text)

    def test_submit_refuses_already_submitted(self):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/reviewSubmissions"] = {"data": [{"id": "s9", "attributes": {"state": "IN_REVIEW"}}]}
        _, failed = run(asc.cmd_version, args(version_cmd="submit", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])

    def test_submit_failure_names_open_submission(self):
        f = Fake()
        f.fail_on = ("POST", "/v1/reviewSubmissionItems")
        err = io.StringIO()
        with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                asc.cmd_version(args(version_cmd="submit", yes=True), f)
        self.assertIn("review submission new1 is left open", err.getvalue())

    def test_submit_refuses_build_not_valid(self):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/appStoreVersions"]["included"][0]["attributes"]["processingState"] = "PROCESSING"
        text, failed = run(asc.cmd_version, args(version_cmd="submit", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])
        self.assertIn("warning: the API cannot attach first-time in-app purchases", text)

    def test_show_works_when_in_review_but_writes_refuse(self):
        f = Fake()
        f.routes[f"/v1/apps/{APP}/appStoreVersions"]["data"] = [
            {**VERSION, "attributes": {**VERSION["attributes"], "appVersionState": "IN_REVIEW"}}]
        text, failed = run(asc.cmd_version, args(), f)
        self.assertFalse(failed)
        self.assertIn("(IN_REVIEW)", text)
        _, failed = run(asc.cmd_version, args(version_cmd="set-release", release="manual", yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])

    def test_show_prefers_editable_then_newest(self):
        f = Fake()
        old = {**VERSION, "id": "v0", "attributes": {**VERSION["attributes"], "versionString": "0.9",
                                                      "appStoreState": "READY_FOR_SALE", "createdDate": "2026-01-01"}}
        new = {**VERSION, "id": "v2", "attributes": {**VERSION["attributes"], "versionString": "1.1",
                                                      "appStoreState": "READY_FOR_SALE", "createdDate": "2026-06-01"}}
        f.routes[f"/v1/apps/{APP}/appStoreVersions"]["data"] = [old, new]
        f.routes["/v1/appStoreVersions/v2/appStoreVersionLocalizations"] = {"data": []}
        text, _ = run(asc.cmd_version, args(), f)
        self.assertIn("version: 1.1", text)

    def test_iap_list_without_price_schedule_prints_none(self):
        f = Fake()
        f.routes["/v2/inAppPurchases/i1/iapPriceSchedule"] = None
        text, failed = run(asc.cmd_iap, args(), f)
        self.assertFalse(failed)
        self.assertIn("price=none", text)

    def test_set_price_text_says_it_replaces_schedule(self):
        text, _ = run(asc.cmd_iap, args(iap_cmd="set-price", product_id="pro.lifetime", price="14.99"), Fake())
        self.assertIn("REPLACES the whole price schedule", text)

    def test_set_name_failure_prints_state_hint(self):
        f = Fake()
        f.fail_on = ("PATCH", "/v1/inAppPurchaseLocalizations/l1")
        err = io.StringIO()
        with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                asc.cmd_iap(args(iap_cmd="set-name", product_id="pro.lifetime", name="N", description=None, yes=True), f)
        self.assertIn("READY_TO_SUBMIT", err.getvalue())
        self.assertIn("portal", err.getvalue())

    def test_missing_en_us_localization_fails_writes(self):
        f = Fake()
        f.routes["/v2/inAppPurchases/i1/inAppPurchaseLocalizations"] = {"data": []}
        f.routes["/v1/appStoreVersions/v1/appStoreVersionLocalizations"] = {"data": []}
        _, failed = run(asc.cmd_iap, args(iap_cmd="set-name", product_id="pro.lifetime", name="N", yes=True), f)
        self.assertTrue(failed)
        _, failed = run(asc.cmd_version, args(version_cmd="set-description", file=__file__, yes=True), f)
        self.assertTrue(failed)
        self.assertEqual(f.writes(), [])
        text, failed = run(asc.cmd_version, args(), f)
        self.assertFalse(failed)
        self.assertIn("0 chars", text)


if __name__ == "__main__":
    unittest.main()
