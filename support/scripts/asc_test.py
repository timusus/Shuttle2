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
        self.build_state = build_state

    def call(self, method, path, params=None, body=None):
        self.calls.append((method, path, body))
        if method != "GET":
            return {"data": {"id": "new1", "attributes": {"state": "WAITING_FOR_REVIEW"}}}
        routes = {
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
                "data": [VERSION], "included": [{"type": "builds", "id": "b1", "attributes": {"version": "26100601"}}]},
            "/v1/appStoreVersions/v1/appStoreVersionLocalizations":
                {"data": [{"id": "vl1", "attributes": {"locale": "en-US", "description": "line one\nline two"}}]},
            "/v1/builds": {"data": [{"id": "b2", "attributes": {"processingState": self.build_state}}]},
        }
        return routes[path]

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


if __name__ == "__main__":
    unittest.main()
