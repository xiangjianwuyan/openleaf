import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


PROJECT = Path(__file__).resolve().parents[1]
SCRIPT = PROJECT / "validation" / "visualize_workflow.py"


class VisualizeWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.evidence = self.root / "validation" / "evidence"
        self.evidence.mkdir(parents=True)
        self.output = self.root / "build" / "visualization"

    def tearDown(self):
        self.temp.cleanup()

    def run_visualizer(self, *args):
        return subprocess.run(
            [sys.executable, str(SCRIPT), *map(str, args)],
            cwd=PROJECT,
            text=True,
            capture_output=True,
            check=False,
        )

    def write_evidence(self, name, payload):
        path = self.evidence / name
        path.write_text(json.dumps(payload), encoding="utf-8")
        return path

    def test_latest_counts_are_not_summed_across_evidence_rounds(self):
        self.write_evidence(
            "older.json",
            {
                "date": "2026-12-14",
                "checks": [
                    {"name": "old pass", "status": "PASS"},
                    {"name": "old fail", "status": "FAIL"},
                ],
            },
        )
        self.write_evidence(
            "newer.json",
            {"date": "2026-12-15", "checks": [{"name": "new pass", "status": "PASS"}]},
        )

        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(summary["latest"]["counts"]["PASS"], 1)
        self.assertEqual(summary["latest"]["counts"]["FAIL"], 0)
        self.assertEqual(len(summary["documents"]), 2)
        self.assertEqual(
            [item["totalChecks"] for item in summary["documents"]], [2, 1]
        )
        self.assertTrue((self.output / "workflow-dashboard.html").is_file())
        self.assertNotIn("totalCounts", summary)

    def test_same_day_latest_uses_check_timestamp_before_path_name(self):
        self.write_evidence(
            "z-earlier.json",
            {
                "date": "2026-12-15",
                "workspace": {"checkedAt": "2026-12-15T10:00:00+08:00"},
                "checks": [{"name": "early", "status": "FAIL"}],
            },
        )
        self.write_evidence(
            "a-later.json",
            {
                "date": "2026-12-15",
                "workspace": {"checkedAt": "2026-12-15T12:00:00+08:00"},
                "checks": [{"name": "late", "status": "PASS"}],
            },
        )

        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertIn("a-later.json", summary["latest"]["source"])
        self.assertEqual(summary["latest"]["counts"]["PASS"], 1)
        self.assertEqual(summary["latest"]["counts"]["FAIL"], 0)

    def test_unknown_status_is_rendered_as_not_run_with_original_value(self):
        self.write_evidence(
            "unknown.json",
            {"checks": [{"id": 1, "name": "unknown", "status": "FLAKY"}]},
        )
        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(summary["latest"]["counts"]["NOT RUN"], 1)
        self.assertEqual(summary["latestChecks"][0]["unknownStatus"], "FLAKY")
        self.assertIn("按 NOT RUN 显示", summary["latestChecks"][0]["note"])

    def test_bad_json_is_listed_and_returns_failure(self):
        (self.evidence / "broken.json").write_text("{broken", encoding="utf-8")
        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 1)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(len(summary["errors"]), 1)
        self.assertIn("broken.json", summary["errors"][0]["path"])
        dashboard = (self.output / "workflow-dashboard.html").read_text("utf-8")
        self.assertIn("证据读取错误", dashboard)

    def test_utf8_bom_json_is_read_successfully(self):
        (self.evidence / "bom.json").write_text(
            "\ufeff" + json.dumps({"checks": [{"status": "PASS"}]}),
            encoding="utf-8",
        )
        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(summary["errors"], [])
        self.assertEqual(summary["latest"]["counts"]["PASS"], 1)

    def test_invalid_explicit_input_is_reported_even_when_default_evidence_exists(self):
        self.write_evidence("valid.json", {"checks": []})
        missing = self.root / "missing.json"
        result = self.run_visualizer(
            "--evidence-dir", self.evidence,
            "--input", missing,
            "--output-dir", self.output,
        )

        self.assertEqual(result.returncode, 1)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(len(summary["documents"]), 1)
        self.assertEqual(len(summary["errors"]), 1)
        self.assertIn("不存在", summary["errors"][0]["error"])

    def test_explicit_non_json_input_is_reported(self):
        text_file = self.root / "notes.txt"
        text_file.write_text("not JSON", encoding="utf-8")
        result = self.run_visualizer(
            "--evidence-dir", self.evidence,
            "--input", text_file,
            "--output-dir", self.output,
        )

        self.assertEqual(result.returncode, 1)
        summary = json.loads((self.output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(len(summary["errors"]), 1)
        self.assertIn(".json", summary["errors"][0]["error"])

    def test_empty_directory_fails_clearly_without_creating_output(self):
        result = self.run_visualizer(
            "--evidence-dir", self.evidence, "--output-dir", self.output
        )

        self.assertEqual(result.returncode, 2)
        self.assertIn("未找到 JSON 证据", result.stderr)
        self.assertFalse(self.output.exists())

    def test_html_escapes_untrusted_evidence_and_title(self):
        self.write_evidence(
            "xss.json",
            {
                "date": "2026-12-15",
                "change": {"goal": "<script>alert(1)</script>"},
                "checks": [
                    {
                        "name": '<img src=x onerror="alert(1)">',
                        "status": "PASS",
                        "note": "<script>bad()</script>",
                    }
                ],
            },
        )
        result = self.run_visualizer(
            "--evidence-dir",
            self.evidence,
            "--output-dir",
            self.output,
            "--title",
            "<svg onload=alert(1)>",
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        dashboard = (self.output / "workflow-dashboard.html").read_text("utf-8")
        self.assertNotIn("<script>alert(1)</script>", dashboard)
        self.assertNotIn('<img src=x onerror="alert(1)">', dashboard)
        self.assertNotIn("<svg onload=alert(1)>", dashboard)
        self.assertIn("&lt;script&gt;alert(1)&lt;/script&gt;", dashboard)
        self.assertIn("&lt;img src=x onerror=&quot;alert(1)&quot;&gt;", dashboard)

    def test_recursive_discovery_skips_build_directory(self):
        self.write_evidence("included.json", {"checks": []})
        build_dir = self.root / "build"
        build_dir.mkdir()
        (build_dir / "ignored.json").write_text('{"checks":[{"status":"FAIL"}]}')
        output = self.root / "out"
        result = self.run_visualizer("--evidence-dir", self.root, "--output-dir", output)

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads((output / "workflow-summary.json").read_text("utf-8"))
        self.assertEqual(len(summary["documents"]), 1)
        self.assertIn("included.json", summary["documents"][0]["source"])


if __name__ == "__main__":
    unittest.main()
