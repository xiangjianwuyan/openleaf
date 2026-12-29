"""文件名：test_visualize_workflow.py
模块：OpenLeaf 验证台账。职责：通过实际命令行检查最近验证的判定与历史证据展示。
"""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


PROJECT = Path(__file__).resolve().parents[1]
SCRIPT = PROJECT / "validation" / "visualize_workflow.py"


class VisualizeWorkflowTests(unittest.TestCase):
    """仅在临时目录写入测试记录，防止样本进入实际交付台账。"""
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.evidence = self.root / "validation" / "evidence"
        self.evidence.mkdir(parents=True)
        self.output = self.root / "build" / "visualization"

    def tearDown(self):
        self.temp.cleanup()

    def run_visualizer(self, *args):
        """子进程不会继承父进程的 -X utf8；两端显式约定中文输出的编码。"""
        return subprocess.run(
            [sys.executable, "-X", "utf8", str(SCRIPT), *map(str, args)],
            cwd=PROJECT,
            encoding="utf-8",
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

    def read_result(self):
        """读取命令输出，让测试同时覆盖 JSON 和离线页面。"""
        result = self.run_visualizer("--evidence-dir", self.evidence, "--output-dir", self.output)
        self.assertEqual(result.returncode, 0, result.stderr)
        return (json.loads((self.output / "workflow-summary.json").read_text("utf-8")),
                (self.output / "workflow-dashboard.html").read_text("utf-8"))

    def test_same_day_missing_invalid_or_equal_times_have_no_winner(self):
        """缺失、无时区或等时的记录都不能按路径假定先后，更不能叠加多个快照。"""
        for left, right in [
            ("", ""), ("", "2026-12-28T03:00:00Z"), ("bad", "2026-12-28T03:00:00Z"),
            ("2026-12-28T14:00:00", "2026-12-28T03:00:00Z"),
            ("2026-12-28T11:00:00+08:00", "2026-12-28T03:00:00Z"),
        ]:
            with self.subTest(left=left, right=right):
                for name, when in [("one", left), ("two", right)]:
                    self.write_evidence(name + ".json", {
                        "date": "2026-12-28", "checks": [{"status": "PASS"}],
                        "workspace": {"checkedAt": when, "commitOrSnapshotId": name},
                    })
                result, page = self.read_result()
                self.assertIsNone(result["latest"])
                self.assertEqual(result["latestChecks"], [])
                self.assertEqual(len(result["latestCandidates"]), 2)
                self.assertIn("无法确定最新", page)
                self.assertNotIn('class="cards"', page)
                self.assertEqual({d["commitOrSnapshotId"] for d in result["documents"]}, {"one", "two"})

    def test_actual_instant_beats_date_and_time_strings(self):
        """不同时区跨日期，按真实时刻确定较晚的一次。"""
        self.write_evidence("z.json", {"date": "2026-12-28",
                                       "workspace": {"checkedAt": "2026-12-28T01:00:00+08:00"}})
        self.write_evidence("a.json", {"date": "2026-12-27",
                                       "workspace": {"checkedAt": "2026-12-27T19:00:00Z"}})
        result, _ = self.read_result()
        self.assertTrue(result["latest"]["source"].endswith("a.json"))

    def test_old_and_new_maintenance_records_do_not_replace_product_checks(self):
        """旧日报按文件名、新日报按显式类型识别；只有日报时也不宣称已验收。"""
        self.write_evidence("daily-review-2026-12-27.json", {"date": "2026-12-27"})
        self.write_evidence("ops.json", {"date": "2026-12-28", "evidenceType": "daily-review"})
        result, page = self.read_result()
        self.assertIsNone(result["latest"])
        self.assertIn("没有可用的产品验证记录", page)
        self.write_evidence("app.json", {"date": "2026-12-26", "checks": [{"status": "FAIL"}]})
        result, page = self.read_result()
        self.assertEqual(result["latest"]["counts"]["FAIL"], 1)
        self.assertEqual(len(result["documents"]), 3)
        self.assertIn("日常复盘", page)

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
