"""Tests for scraper state handling and finalization order."""

# Imported Libraries
import json
import sys
import tempfile
import unittest
from logging.handlers import RotatingFileHandler
from pathlib import Path
from unittest.mock import MagicMock, patch

import pandas as pd

from analytics.scrapers import spitogatos_scraper as scraper


def make_config(**overrides):
    values = dict(
        full=False,
        mode="normal",
        max_pages=1,
        display_mode="auto",
        push_backend=False,
        backend_url="http://example.test/api/external-import/listings",
        api_key="",
        replay_failed=False,
        push_only=False,
        image_only=False,
        cleanup_failed=False,
        headless=True,
        debug=False,
    )
    values.update(overrides)
    return scraper.ScraperConfig(**values)


def make_browser_mocks():
    sync = MagicMock()
    pw = MagicMock()
    browser = MagicMock()
    context = MagicMock()
    page = MagicMock()

    page.evaluate.return_value = "test-agent"
    sync.start.return_value = pw
    pw.chromium.launch.return_value = browser
    browser.new_context.return_value = context
    context.new_page.return_value = page

    return sync, browser, context, page


class TestSpitogatosPipeline(unittest.TestCase):

    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.root = Path(self.temp_dir.name)
        self.csv = self.root / "listings.csv"
        self.history = self.root / "history.csv"
        self.state_file = self.root / "scraper_state.json"

        self.patchers = [
            patch.object(scraper, "DATA_DIR", self.root),
            patch.object(scraper, "LATEST_CSV", self.csv),
            patch.object(scraper, "HISTORY_AGG_CSV", self.history),
            patch.object(scraper, "IMAGES_DIR", self.root / "images"),
            patch.object(scraper, "FAILED_DIR", self.root / "failed_payloads"),
        ]
        for patcher in self.patchers:
            patcher.start()

    def tearDown(self):
        for patcher in reversed(self.patchers):
            patcher.stop()
        self.temp_dir.cleanup()

    def test_explicit_incomplete_phase_two_is_not_complete(self):
        state = {
            "phase_1_complete": True,
            "all_property_data": [{"url": "https://example.test/1"}],
            "phase_2_complete": False,
            "last_detail_index": 0,
        }

        self.assertFalse(scraper.scrape_state_is_complete(state))

    def test_legacy_state_falls_back_to_last_detail_index(self):
        state = {
            "phase_1_complete": True,
            "all_property_data": [{"url": "https://example.test/1"}],
            "last_detail_index": 0,
        }

        self.assertTrue(scraper.scrape_state_is_complete(state))

    def test_complete_state_skips_browser_and_finalizes(self):
        state = {
            "phase_1_complete": True,
            "phase_2_complete": True,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")

        calls = []

        def record_finalize(config, df, df_validated, user_agent, state_file):
            calls.append((user_agent, state_file, len(df)))

        with patch.object(
            scraper, "prepare_listing_frames", side_effect=lambda df: (df, df)
        ), patch.object(
            scraper, "finalize_outputs", side_effect=record_finalize
        ), patch.object(
            scraper, "setup_display", side_effect=AssertionError("display must not start")
        ), patch.object(
            scraper, "sync_playwright", side_effect=AssertionError("browser must not start")
        ):
            scraper.run_scraper(make_config())

        self.assertEqual(calls, [(scraper.IMAGE_ONLY_USER_AGENT, self.state_file, 1)])

    def test_incomplete_phase_two_does_not_finalize(self):
        state = {
            "phase_1_complete": True,
            "phase_2_complete": False,
            "last_detail_index": -1,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", side_effect=[False, False]), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(
                    scraper, "close_and_rotate",
                    return_value=(browser, context, page, "test-agent")
                ), \
                patch.object(scraper.time, "sleep"), \
                patch.object(
                    scraper, "prepare_listing_frames",
                    side_effect=AssertionError("must not prepare incomplete data")
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=AssertionError("must not finalize incomplete data")
                ):
            scraper.run_scraper(make_config())

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertFalse(saved["phase_2_complete"])

    def test_incomplete_phase_one_does_not_finalize(self):
        state = {
            "phase_1_complete": False,
            "last_page": 0,
            "all_property_data": [],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", side_effect=[False, False]), \
                patch.object(
                    scraper, "close_and_rotate",
                    return_value=(browser, context, page, "test-agent")
                ), \
                patch.object(scraper.time, "sleep"), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=AssertionError("must not finalize incomplete data")
                ):
            scraper.run_scraper(make_config())

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertFalse(saved["phase_1_complete"])

    def test_finalize_outputs_images_before_push_and_clears_state(self):
        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
            "image_paths_local": None,
        }])
        old = fresh.copy()
        old["url"] = "https://example.test/old"
        old["image_paths_local"] = "data/images/old/keep.jpg"
        df = pd.concat([old, fresh], ignore_index=True)
        self.state_file.write_text("{}", encoding="utf-8")

        events = []
        pushed = []

        def fake_image_pipeline(
            frame, today_str, user_agent, download_df=None,
            active_urls=None, manage_metadata=True
        ):
            events.append("image")
            saved = pd.read_csv(self.csv)
            self.assertEqual(len(saved), 2)
            self.assertTrue(self.history.exists())
            frame.at[1, "image_paths_local"] = "data/images/1/a.jpg"
            return frame

        def fake_push(frame, api_url=None, api_key=None):
            events.append("push")
            pushed.append(frame.copy())
            return (1, 0)

        with patch.object(scraper, "run_image_pipeline", side_effect=fake_image_pipeline), \
                patch.object(scraper, "push_to_backend", side_effect=fake_push):
            scraper.finalize_outputs(
                make_config(full=True, push_backend=True),
                df,
                fresh,
                "test-agent",
                self.state_file,
            )

        self.assertEqual(events, ["image", "push"])
        self.assertFalse(self.state_file.exists())
        self.assertEqual(len(pushed), 1)
        self.assertEqual(list(pushed[0]["url"]), ["https://example.test/1"])
        self.assertEqual(pushed[0].iloc[0]["image_paths_local"], "data/images/1/a.jpg")

    def test_finalize_outputs_keeps_state_when_push_fails(self):
        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
        }])
        self.state_file.write_text("{}", encoding="utf-8")

        with patch.object(scraper, "run_image_pipeline"), \
                patch.object(scraper, "push_to_backend", return_value=(0, 1)):
            scraper.finalize_outputs(
                make_config(push_backend=True),
                fresh.copy(),
                fresh.copy(),
                "test-agent",
                self.state_file,
            )

        self.assertTrue(self.state_file.exists())

    def test_finalize_outputs_keeps_state_when_no_payload_was_accepted(self):
        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
        }])
        self.state_file.write_text("{}", encoding="utf-8")

        with patch.object(scraper, "run_image_pipeline"), \
                patch.object(scraper, "push_to_backend", return_value=None):
            scraper.finalize_outputs(
                make_config(push_backend=True),
                fresh.copy(),
                fresh.copy(),
                "test-agent",
                self.state_file,
            )

        self.assertTrue(self.state_file.exists())

    def test_finalize_outputs_keeps_state_and_still_pushes_after_image_failure(self):
        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
        }])
        self.state_file.write_text("{}", encoding="utf-8")

        pushed = []

        def fake_push(frame, api_url=None, api_key=None):
            pushed.append(frame.copy())
            return (1, 0)

        with patch.object(
            scraper, "run_image_pipeline", side_effect=RuntimeError("image failure")
        ), patch.object(scraper, "push_to_backend", side_effect=fake_push):
            scraper.finalize_outputs(
                make_config(full=True, push_backend=True),
                fresh.copy(),
                fresh.copy(),
                "test-agent",
                self.state_file,
            )

        self.assertTrue(self.state_file.exists())
        self.assertEqual(len(pushed), 1)

    def test_prepare_listing_frames_preserves_saved_image_paths(self):
        pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
            "image_paths_local": "data/images/1/a.jpg",
        }]).to_csv(self.csv, index=False)
        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
        }])

        with patch.object(scraper, "validate_df_with_report", side_effect=lambda df: df.copy()):
            _, merged = scraper.prepare_listing_frames(fresh)

        self.assertEqual(merged.iloc[0]["image_paths_local"], "data/images/1/a.jpg")

    def test_negative_quick_info_floor_is_preserved(self):
        html = (
            '<html><ul class="property__info">'
            '<li id="property-info-floor">-1</li>'
            '</ul></html>'
        )

        details = scraper.parse_property_page(html)

        self.assertEqual(details.get("floor"), -1)

    def test_acknowledged_skips_are_not_counted_as_push_failures(self):
        response = MagicMock()
        response.status_code = 200
        response.json.return_value = {
            "received": 2,
            "imported": 1,
            "skipped": 1,
        }

        with patch.object(scraper.requests, "post", return_value=response):
            imported, failed = scraper.send_chunks_to_backend(
                [{}, {}], "http://example.test/api", "key", save_failed=False
            )

        self.assertEqual((imported, failed), (1, 0))

    def test_replay_removes_acknowledged_chunk_with_skipped_rows(self):
        scraper.FAILED_DIR.mkdir(parents=True, exist_ok=True)
        chunk_path = scraper.FAILED_DIR / "failed_chunk_0000.json"
        chunk_path.write_text(json.dumps([{}, {}]), encoding="utf-8")

        with patch.object(scraper, "send_chunks_to_backend", return_value=(1, 0)):
            scraper.replay_failed_payloads("http://example.test/api", "key")

        self.assertFalse(chunk_path.exists())

    def test_replay_fills_missing_scrape_date_from_file_name(self):
        scraper.FAILED_DIR.mkdir(parents=True, exist_ok=True)
        chunk_path = scraper.FAILED_DIR / "failed_chunk_20261115_190058_offset300.json"
        chunk_path.write_text(
            json.dumps([{}, {"dateScraped": "2026-11-02"}]), encoding="utf-8"
        )

        with patch.object(scraper, "send_chunks_to_backend", return_value=(2, 0)) as send:
            scraper.replay_failed_payloads("http://example.test/api", "key")

        sent = send.call_args.args[0]
        self.assertEqual(
            [dto["dateScraped"] for dto in sent], ["2026-11-15", "2026-11-02"]
        )

    def test_iso_date_accepts_only_the_scraper_format(self):
        self.assertEqual(scraper.iso_date("2026-10-13"), "2026-10-13")
        for value in (20261013, 20261013.0, 0, float("nan"), None, "", "13/10/2026", "2026-13-40"):
            with self.subTest(value=value):
                self.assertIsNone(scraper.iso_date(value))

    def test_push_payload_includes_scrape_date(self):
        row = {
            "url": "https://example.test/1",
            "description": "Description",
            "price": 1000,
            "Μέγεθος": 60,
        }
        df = pd.DataFrame([
            {**row, "date_scraped": "2026-10-13"},
            {**row, "date_scraped": None},
            {**row, "date_scraped": "not a date"},
        ])

        with patch.object(scraper, "send_chunks_to_backend", return_value=(3, 0)) as send:
            scraper.push_to_backend(df, "http://example.test/api", "key")

        sent = send.call_args.args[0]
        self.assertEqual([dto["dateScraped"] for dto in sent], ["2026-10-13", None, None])

    def test_unparseable_characteristics_do_not_block_later_matches(self):
        html = """
        <dl class="property__details">
          <dt>Έτος κατασκευής</dt><dd>no year</dd>
          <dt>Έτος Κατασκευής</dt><dd>2010</dd>
          <dt>Όροφος</dt><dd>n/a</dd>
          <dt>όροφος</dt><dd>3</dd>
        </dl>
        """

        details = scraper.parse_property_page(html)

        self.assertEqual(details.get("yearBuilt"), 2010)
        self.assertEqual(details.get("floor"), 3)

    def test_download_image_closes_response_on_early_return(self):
        response = MagicMock()
        response.status_code = 404
        response.__enter__.return_value = response
        response.__exit__.side_effect = lambda *args: response.close()
        url = "https://images.spitogatos.gr/missing.jpg"

        with patch.object(scraper.requests, "get", return_value=response):
            result = scraper.download_image(url, self.root / "images", "agent", "ref")

        self.assertIsNone(result)
        response.close.assert_called_once()

    def test_download_image_closes_each_response_across_retries(self):
        first = MagicMock()
        first.status_code = 500
        first.__enter__.return_value = first
        first.__exit__.side_effect = lambda *args: first.close()
        second = MagicMock()
        second.status_code = 404
        second.__enter__.return_value = second
        second.__exit__.side_effect = lambda *args: second.close()
        url = "https://images.spitogatos.gr/retry.jpg"

        with patch.object(scraper.requests, "get", side_effect=[first, second]), \
                patch.object(scraper.time, "sleep"):
            result = scraper.download_image(url, self.root / "images", "agent", "ref")

        self.assertIsNone(result)
        first.close.assert_called_once()
        second.close.assert_called_once()

    def test_image_extension_check_matches_suffix_only(self):
        self.assertFalse(
            scraper.is_valid_image_url("https://images.spitogatos.gr/foo.png.svg")
        )
        self.assertTrue(
            scraper.is_valid_image_url("https://images.spitogatos.gr/foo.jpg")
        )

    def test_parse_property_page_rejects_misleading_extension(self):
        html = """
        <img src="https://images.spitogatos.gr/foo.png.svg">
        <img src="https://images.spitogatos.gr/bar.jpg">
        """

        details = scraper.parse_property_page(html)

        self.assertEqual(details.get("images"), ["https://images.spitogatos.gr/bar.jpg"])

    def test_trailing_slash_url_uses_listing_id_folder(self):
        url = "https://www.spitogatos.gr/aggelia/123/"

        self.assertEqual(scraper.listing_id_from_url(url), "123")

        df = pd.DataFrame([{"url": url, "images": []}])
        scraper.run_image_pipeline(df, "2026-11-29", "agent", download_df=None)

        self.assertFalse((scraper.IMAGES_DIR / "meta.json").exists())
        self.assertTrue((scraper.IMAGES_DIR / "123" / "meta.json").exists())

    def test_cli_action_flags_are_mutually_exclusive(self):
        parser = scraper.build_parser()

        with self.assertRaises(SystemExit):
            parser.parse_args(["--push-only", "--replay-failed"])

        with self.assertRaises(SystemExit):
            parser.parse_args(["--image-only", "--cleanup-failed"])

    def test_cli_rejects_non_positive_max_pages(self):
        with patch.object(sys, "argv", ["prog", "--max-pages", "0"]):
            with self.assertRaises(SystemExit):
                scraper.parse_args()

    def test_round_int_uses_nearest_integer(self):
        self.assertEqual(scraper.round_int(20.9), 21)
        self.assertEqual(scraper.round_int(19.9), 20)
        self.assertIsNone(scraper.round_int(None))

    def test_push_payload_uses_rounded_numeric_fields(self):
        captured = []

        def capture(payload, api_url, api_key, save_failed=True):
            captured.extend(payload)
            return (len(payload), 0)

        df = pd.DataFrame([{
            "url": "https://example.test/1",
            "title": "Listing",
            "description": "Description",
            "address": "Athens",
            "price": 1000.6,
            "Μέγεθος": 60.6,
            "price_per_m2": 16.6,
            "floor": 2.6,
            "yearBuilt": 1999.6,
            "bedrooms": 2.6,
            "bathrooms": 1.6,
        }])

        with patch.object(scraper, "send_chunks_to_backend", side_effect=capture):
            scraper.push_to_backend(df, "http://example.test/api", "key")

        self.assertEqual(captured[0]["price"], 1001)
        self.assertEqual(captured[0]["sizeM2"], 61)
        self.assertEqual(captured[0]["pricePerM2"], 17)
        self.assertEqual(captured[0]["floor"], 3)
        self.assertEqual(captured[0]["yearBuilt"], 2000)
        self.assertEqual(captured[0]["bedrooms"], 3)
        self.assertEqual(captured[0]["bathrooms"], 2)

    def test_validation_normalizes_all_optional_numeric_columns(self):
        df = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "Μέγεθος": 100,
            "price_per_m2": 10,
        }])

        validated = scraper.validate_df_with_report(df)

        self.assertEqual(len(validated), 1)
        for column in ("floor", "yearBuilt", "bedrooms", "bathrooms"):
            self.assertIn(column, validated.columns)
            self.assertTrue(pd.isna(validated.iloc[0][column]))

    def test_validation_reports_missing_required_columns(self):
        df = pd.DataFrame([{"url": "https://example.test/1"}])

        validated = scraper.validate_df_with_report(df)

        self.assertTrue(validated.empty)

    def test_log_file_path_is_anchored_to_analytics_directory(self):
        with patch.object(scraper, "RotatingFileHandler") as handler, \
                patch.object(scraper.logging, "basicConfig"):
            scraper.setup_logging()

        args, _ = handler.call_args
        self.assertEqual(args[0], scraper.BASE_DIR / "scraper.log")

    def test_keyboard_interrupt_saves_state_before_first_checkpoint(self):
        state = {
            "phase_1_complete": False,
            "last_page": 0,
            "all_property_data": [],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", side_effect=KeyboardInterrupt), \
                patch.object(scraper, "close_and_rotate"), \
                self.assertRaises(KeyboardInterrupt):
            scraper.run_scraper(make_config())

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertEqual(saved["last_page"], 0)
        self.assertEqual(saved["all_property_data"], [])

    def test_finalization_interrupt_does_not_recreate_cleared_state(self):
        state = {
            "phase_1_complete": True,
            "phase_2_complete": False,
            "last_detail_index": -1,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()
        page.content.return_value = "<html></html>"
        page.query_selector.return_value = None

        def interrupt_after_clear(config, df, df_validated, user_agent, state_file):
            state_file.unlink(missing_ok=True)
            raise KeyboardInterrupt

        fresh = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "price_per_m2": 10,
            "Μέγεθος": 100,
        }])

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper, "close_and_rotate"), \
                patch.object(scraper.time, "sleep"), \
                patch.object(
                    scraper, "prepare_listing_frames",
                    return_value=(fresh, fresh)
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=interrupt_after_clear
                ), \
                self.assertRaises(KeyboardInterrupt):
            scraper.run_scraper(make_config())

        self.assertFalse(self.state_file.exists())

    def test_normal_image_pipeline_collects_folders_not_in_active_urls(self):
        today = "2026-11-29"
        old_day = "2026-10-01"
        active_url = "https://www.spitogatos.gr/aggelia/123"
        inactive_url = "https://www.spitogatos.gr/aggelia/456"

        urls = (
            ("123", active_url),
            ("456", inactive_url),
            ("999", "https://example.test/999"),
        )
        for listing_id, url in urls:
            folder = scraper.IMAGES_DIR / listing_id
            folder.mkdir(parents=True, exist_ok=True)
            (folder / "meta.json").write_text(
                json.dumps({
                    "url": url,
                    "first_seen": "2020-01-01",
                    "last_seen": old_day,
                }),
                encoding="utf-8",
            )
            (folder / "a.jpg").write_bytes(b"stale")

        df = pd.DataFrame([
            {"url": active_url, "images": []},
            {"url": inactive_url, "images": []},
        ])

        scraper.run_image_pipeline(df, today, "agent", active_urls={active_url})

        active_meta = json.loads(
            (scraper.IMAGES_DIR / "123" / "meta.json").read_text(encoding="utf-8")
        )
        self.assertEqual(active_meta["last_seen"], today)
        self.assertFalse((scraper.IMAGES_DIR / "456").exists())
        self.assertFalse((scraper.IMAGES_DIR / "999").exists())

    def test_image_only_skips_metadata_updates_and_garbage_collection(self):
        old_day = "2026-10-01"
        folder = scraper.IMAGES_DIR / "123"
        folder.mkdir(parents=True, exist_ok=True)
        meta_path = folder / "meta.json"
        meta_path.write_text(
            json.dumps({"url": "https://example.test/123", "last_seen": old_day}),
            encoding="utf-8",
        )
        stale = scraper.IMAGES_DIR / "999"
        stale.mkdir(parents=True, exist_ok=True)
        (stale / "meta.json").write_text(
            json.dumps({"url": "https://example.test/999", "last_seen": old_day}),
            encoding="utf-8",
        )

        df = pd.DataFrame([{"url": "https://example.test/123", "images": []}])
        scraper.run_image_pipeline(df, "2026-11-29", "agent", manage_metadata=False)

        self.assertTrue(stale.exists())
        self.assertEqual(
            json.loads(meta_path.read_text(encoding="utf-8"))["last_seen"], old_day
        )

        self.csv.write_text("url,images\nhttps://example.test/123,[]\n", encoding="utf-8")
        with patch.object(scraper, "run_image_pipeline") as pipeline:
            scraper.run_image_only(make_config())

        self.assertFalse(pipeline.call_args.kwargs["manage_metadata"])

    def test_phase_two_size_update_recomputes_price_per_m2(self):
        state = {
            "phase_1_complete": True,
            "phase_2_complete": False,
            "last_detail_index": -1,
            "all_property_data": [{
                "url": "https://example.test/1",
                "price": 1000,
                "Μέγεθος": 100,
                "price_per_m2": 10,
            }],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()
        page.content.return_value = "<html></html>"
        page.query_selector.return_value = None
        captured = []

        def capture_frame(df):
            captured.append(df.copy())
            return None, None

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(
                    scraper, "parse_property_page", return_value={"Μέγεθος": 25.0}
                ), \
                patch.object(
                    scraper, "prepare_listing_frames", side_effect=capture_frame
                ), \
                patch.object(scraper, "finalize_outputs") as finalize:
            scraper.run_scraper(make_config())

        finalize.assert_not_called()
        self.assertEqual(captured[0].iloc[0]["price_per_m2"], 40.0)

    def test_out_of_range_price_per_m2_is_rejected(self):
        records = [{
            "price": 10000,
            "Μέγεθος": 25,
            "price_per_m2": 100,
        }]

        scraper.recompute_price_per_m2(records)
        validated = scraper.validate_df_with_report(pd.DataFrame(records))

        self.assertEqual(records[0]["price_per_m2"], 400.0)
        self.assertTrue(validated.empty)

    def test_end_of_search_results_finalizes_before_max_pages(self):
        state = {
            "phase_1_complete": False,
            "last_page": 1,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()
        page.content.return_value = "<html></html>"
        page.query_selector.return_value = None
        finalized = []

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(scraper, "parse_property_page", return_value={}), \
                patch.object(
                    scraper, "prepare_listing_frames",
                    return_value=(pd.DataFrame(), pd.DataFrame())
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=lambda *args: finalized.append(args)
                ):
            scraper.run_scraper(make_config(max_pages=5))

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertTrue(saved["phase_1_complete"])
        self.assertEqual(len(finalized), 1)

    def test_low_article_count_finalizes_as_end_of_results(self):
        self.state_file.write_text("{}", encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()
        page.content.return_value = """
        <article class="ordered-element">
          <a class="tile__link" href="/aggelia/2"></a>
          <h3 class="tile__title">Ακίνητο, 80 τ.μ.</h3>
          <h3 class="tile__location">Athens</h3>
          <span class="price__text">1200</span>
        </article>
        """
        page.query_selector.return_value = None
        finalized = []

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(scraper, "parse_property_page", return_value={}), \
                patch.object(
                    scraper, "prepare_listing_frames",
                    return_value=(pd.DataFrame(), pd.DataFrame())
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=lambda *args: finalized.append(args)
                ):
            scraper.run_scraper(make_config(max_pages=5))

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertTrue(saved["phase_1_complete"])
        self.assertEqual(len(finalized), 1)

    def test_rotation_failure_skips_phase_two(self):
        state = {
            "phase_1_complete": False,
            "last_page": 0,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = make_browser_mocks()

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=False), \
                patch.object(
                    scraper, "close_and_rotate", side_effect=RuntimeError("rotate failed")
                ), \
                patch.object(scraper.time, "sleep"), \
                patch.object(
                    scraper, "parse_property_page",
                    side_effect=AssertionError("phase 2 must be skipped")
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=AssertionError("must not finalize")
                ):
            scraper.run_scraper(make_config())

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertFalse(saved["phase_1_complete"])
        browser.close.assert_not_called()
        context.close.assert_not_called()

    def test_non_integer_optional_values_are_rejected(self):
        df = pd.DataFrame([{
            "url": "https://example.test/1",
            "price": 1000,
            "Μέγεθος": 100,
            "price_per_m2": 10,
            "bathrooms": 1.5,
        }])

        validated = scraper.validate_df_with_report(df)

        self.assertTrue(validated.empty)

    def test_image_url_host_must_be_spitogatos(self):
        self.assertTrue(
            scraper.is_valid_image_url("https://images.spitogatos.gr/photo.jpg")
        )
        self.assertFalse(
            scraper.is_valid_image_url("https://evil.example/spitogatos/photo.jpg")
        )
        self.assertFalse(
            scraper.is_valid_image_url("https://notspitogatos.evil/photo.jpg")
        )

    def test_property_page_rejects_third_party_image_hosts(self):
        html = """
        <img src="https://evil.example/spitogatos/photo.jpg">
        <img src="https://images.spitogatos.gr/real.jpg">
        """

        details = scraper.parse_property_page(html)

        self.assertEqual(details.get("images"), ["https://images.spitogatos.gr/real.jpg"])

    def test_interrupted_download_does_not_leave_partial_file(self):
        url = "https://images.spitogatos.gr/interrupted.jpg"
        response = MagicMock()
        response.status_code = 200
        response.__enter__.return_value = response

        def close_response(*args):
            response.close()
            return False

        response.__exit__.side_effect = close_response

        def interrupted_chunks(*args, **kwargs):
            yield b"x" * 3000
            raise KeyboardInterrupt

        response.iter_content.side_effect = interrupted_chunks

        with patch.object(scraper.requests, "get", return_value=response):
            with self.assertRaises(KeyboardInterrupt):
                scraper.download_image(url, self.root / "images", "agent", "ref")

        listing_folder = self.root / "images"
        if listing_folder.exists():
            self.assertEqual(list(listing_folder.iterdir()), [])
        response.close.assert_called_once()

    def make_timeout_page(self):
        sync, browser, context, page = make_browser_mocks()
        page.title.return_value = ""
        page.content.return_value = "<html><body></body></html>"
        page.wait_for_selector.side_effect = Exception("selector timeout")
        page.query_selector.return_value = None
        return sync, browser, context, page

    def test_selector_timeout_on_loaded_empty_page_finalizes(self):
        state = {
            "phase_1_complete": False,
            "last_page": 1,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = self.make_timeout_page()
        finalized = []

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(scraper, "parse_property_page", return_value={}), \
                patch.object(
                    scraper, "prepare_listing_frames",
                    return_value=(pd.DataFrame(), pd.DataFrame())
                ), \
                patch.object(
                    scraper, "finalize_outputs",
                    side_effect=lambda *args: finalized.append(args)
                ):
            scraper.run_scraper(make_config(max_pages=5))

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertTrue(saved["phase_1_complete"])
        self.assertEqual(len(finalized), 1)

    def test_selector_timeout_on_blocked_page_does_not_finalize(self):
        state = {
            "phase_1_complete": False,
            "last_page": 1,
            "all_property_data": [{"url": "https://example.test/1"}],
        }
        self.state_file.write_text(json.dumps(state), encoding="utf-8")
        sync, browser, context, page = self.make_timeout_page()
        page.title.return_value = "Access Denied"

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(scraper, "prepare_listing_frames") as prepare, \
                patch.object(scraper, "finalize_outputs") as finalize:
            scraper.run_scraper(make_config(max_pages=5))

        saved = json.loads(self.state_file.read_text(encoding="utf-8"))
        self.assertFalse(saved["phase_1_complete"])
        prepare.assert_not_called()
        finalize.assert_not_called()

    def test_selector_timeout_on_first_page_does_not_finalize(self):
        self.state_file.write_text("{}", encoding="utf-8")
        sync, browser, context, page = self.make_timeout_page()

        with patch.object(scraper, "setup_display", return_value=None), \
                patch.object(scraper, "sync_playwright", return_value=sync), \
                patch.object(scraper, "get_stealth_ua", return_value="test-agent"), \
                patch.object(scraper, "Stealth"), \
                patch.object(scraper, "safe_get", return_value=True), \
                patch.object(scraper, "handle_cookies", return_value=True), \
                patch.object(scraper.time, "sleep"), \
                patch.object(scraper, "prepare_listing_frames") as prepare, \
                patch.object(scraper, "finalize_outputs") as finalize:
            scraper.run_scraper(make_config(max_pages=5))

        prepare.assert_not_called()
        finalize.assert_not_called()


if __name__ == "__main__":
    unittest.main()
