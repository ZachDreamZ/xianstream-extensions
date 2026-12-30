"""Offline regression tests: no fixture contacts any public or private source."""
import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import urllib.error

from scripts import health_check as health


class ConfirmationTests(unittest.TestCase):
    def result(self, status, detail="fixture"):
        return health.ProbeResult("fixture", status, 10, detail)

    def test_ok_warn_skip_never_retried(self):
        for status in ("OK", "WARN", "SKIP"):
            with self.subTest(status=status), \
                patch.object(health, "probe_extension", return_value=self.result(status)) as probe, \
                patch.object(health.time, "sleep") as sleep:
                result = health.probe_with_confirmation("fixture", "fixture-UA")
                self.assertEqual(result.status, status)
                self.assertEqual(result.attempts, 1)
                probe.assert_called_once_with("fixture", "fixture-UA")
                sleep.assert_not_called()

    def test_fail_confirmed_once(self):
        for status in ("OK", "WARN", "FAIL"):
            with self.subTest(status=status), \
                patch.object(health, "probe_extension", side_effect=[
                    self.result("FAIL", "initial failure"), self.result(status, "confirmation")
                ]) as probe, patch.object(health.time, "sleep") as sleep:
                result = health.probe_with_confirmation("fixture", "fixture-UA")
                self.assertEqual(result.status, status)
                self.assertEqual(result.attempts, 2)
                self.assertEqual(result.latency_ms, 20)
                self.assertIn("Initial FAIL: initial failure", result.detail)
                self.assertIn(f"confirmation {status}: confirmation", result.detail)
                self.assertEqual(probe.call_count, 2)
                sleep.assert_called_once_with(2)

    def test_rate_limit_and_access_statuses_remain_warn(self):
        for code in (403, 429, 503, 525, 526):
            failure = urllib.error.HTTPError("https://example.invalid", code, "fixture", None, None)
            with self.subTest(code=code), patch.object(health, "fetch_text", side_effect=failure) as fetch, \
                patch.object(health.time, "sleep") as sleep:
                result = health.probe_with_confirmation("internet-archive", "fixture-UA")
                self.assertEqual(result.status, "WARN")
                self.assertEqual(result.attempts, 1)
                fetch.assert_called_once()
                sleep.assert_not_called()

    def test_configured_source_skip_no_network(self):
        with patch.object(health, "fetch_text") as fetch:
            result = health.probe_with_confirmation("jellyfin-emby", "fixture-UA")
            self.assertEqual(result.status, "SKIP")
            fetch.assert_not_called()


class CliTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "manifests").mkdir()
        (self.root / "extensions" / "fixture").mkdir(parents=True)
        (self.root / "apk").mkdir()
        entry = {"pkg": "org.example.fixture", "version": "2.0.1", "code": 1, "apk": "fixture.apk"}
        (self.root / "manifests" / "fixture.json").write_text(json.dumps(entry))
        (self.root / "index.min.json").write_text(json.dumps([entry]))
        (self.root / "extensions" / "fixture" / "build.gradle.kts").write_text(
            'versionName = "2.0.1"\nversionCode = 1\n'
        )
        (self.root / "apk" / "fixture.apk").touch()
        self.report = self.root / "health-report.json"
        self.summary = self.root / "summary.md"

    def run_cli(self, statuses, strict=True, static_only=False):
        args = ["--json", str(self.report)]
        if strict:
            args += ["--strict"]
        if static_only:
            args += ["--static-only"]
        results = [health.ProbeResult("fixture", status, 3, f"probe {status}") for status in statuses]
        with patch.object(health, "probe_extension", side_effect=results) as probe, \
            patch.object(health.time, "sleep"), \
            patch.dict(health.os.environ, {"GITHUB_STEP_SUMMARY": str(self.summary)}), \
            contextlib.redirect_stdout(io.StringIO()):
            code = health.main(args, root=self.root)
        payload = json.loads(self.report.read_text())
        self.assertIn("XianStream Extensions Health Check", self.summary.read_text())
        self.assertEqual(probe.call_count, len(statuses))
        return code, payload

    def test_ok_skip_warn_exit_zero(self):
        for status in ("OK", "SKIP", "WARN"):
            with self.subTest(status=status):
                code, payload = self.run_cli([status])
                self.assertEqual(code, 0)
                self.assertEqual(payload["probes"][0]["status"], status)
                self.assertEqual(payload["probes"][0]["attempts"], 1)

    def test_transient_fail_recovers(self):
        code, payload = self.run_cli(["FAIL", "OK"])
        self.assertEqual(code, 0)
        self.assertEqual(payload["probes"][0]["status"], "OK")
        self.assertEqual(payload["probes"][0]["attempts"], 2)

    def test_fail_then_warn_is_not_confirmed(self):
        code, payload = self.run_cli(["FAIL", "WARN"])
        self.assertEqual(code, 0)
        self.assertEqual(payload["probes"][0]["status"], "WARN")

    def test_repeat_fail_strict_exit_one_preserves_report(self):
        code, payload = self.run_cli(["FAIL", "FAIL"])
        self.assertEqual(code, 1)
        self.assertEqual(payload["probes"][0]["status"], "FAIL")
        self.assertEqual(payload["probes"][0]["attempts"], 2)

    def test_manual_non_strict_preserves_report_and_exits_zero(self):
        code, payload = self.run_cli(["FAIL", "FAIL"], strict=False)
        self.assertEqual(code, 0)
        self.assertEqual(payload["probes"][0]["status"], "FAIL")

    def test_static_mismatch_fails_without_network(self):
        (self.root / "index.min.json").write_text("[]")
        code, payload = self.run_cli([], strict=False, static_only=True)
        self.assertEqual(code, 1)
        self.assertTrue(payload["static_errors"])
        self.assertEqual(payload["probes"], [])

    def test_static_index_code_drift_fails(self):
        index = json.loads((self.root / "index.min.json").read_text())
        index[0]["code"] = 99
        (self.root / "index.min.json").write_text(json.dumps(index))
        code, payload = self.run_cli([], static_only=True)
        self.assertEqual(code, 1)
        self.assertIn("out of sync", " ".join(payload["static_errors"]))

    def test_duplicate_and_orphan_packages_fail(self):
        index = json.loads((self.root / "index.min.json").read_text())
        index.extend([dict(index[0]), dict(index[0], pkg="org.example.orphan")])
        (self.root / "index.min.json").write_text(json.dumps(index))
        code, payload = self.run_cli([], static_only=True)
        self.assertEqual(code, 1)
        self.assertIn("duplicate package", " ".join(payload["static_errors"]))
        self.assertIn("orphaned package", " ".join(payload["static_errors"]))

    def test_generated_source_id_matches_but_wrong_index_id_fails(self):
        manifest_path = self.root / "manifests" / "fixture.json"
        index_path = self.root / "index.min.json"
        manifest = json.loads(manifest_path.read_text())
        source = {"name": "Fixture", "lang": "en", "baseUrl": "https://example.invalid", "versionId": 2}
        manifest["sources"] = [source]
        manifest_path.write_text(json.dumps(manifest))
        expected = dict(source)
        del expected["versionId"]
        expected["id"] = health.generate_source_id("Fixture", "en", 2)
        index = [dict(manifest, sources=[expected])]
        index_path.write_text(json.dumps(index))
        self.assertEqual(self.run_cli([], static_only=True)[0], 0)
        expected["id"] += 1
        index_path.write_text(json.dumps(index))
        self.assertEqual(self.run_cli([], static_only=True)[0], 1)

    def test_gradle_version_code_prefix_is_not_match(self):
        path = self.root / "extensions" / "fixture" / "build.gradle.kts"
        path.write_text('versionName = "2.0.1"\nversionCode = 11\n')
        code, payload = self.run_cli([], static_only=True)
        self.assertEqual(code, 1)
        self.assertIn("versionCode", " ".join(payload["static_errors"]))

    def test_static_only_valid_exits_zero(self):
        code, payload = self.run_cli([], static_only=True)
        self.assertEqual(code, 0)
        self.assertEqual(payload, {"static_errors": [], "probes": []})


if __name__ == "__main__":
    unittest.main()
