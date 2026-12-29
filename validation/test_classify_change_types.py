"""文件名：test_classify_change_types.py。模块：CI。职责：回归变更分类和必需检查。"""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from validation.classify_change_types import classify_git, classify_paths, collect_changed_paths, parse_name_status_z
from validation.require_checks import enforce
from validate_archive import check_archive


class ChangeTypeClassificationTests(unittest.TestCase):
    def test_core_test_only_runs_core_suite(self):
        result = classify_paths(["core-tests/NewParserTest.java"])
        self.assertEqual(result["mode"], "core")
        self.assertTrue(result["core"])
        self.assertFalse(result["rn"])
        self.assertFalse(result["android"])

    def test_core_production_change_runs_core_and_android(self):
        result = classify_paths(["app/src/main/java/org/openleaf/reader/core/Parser.java"])
        self.assertEqual(result["mode"], "core+android")
        self.assertTrue(result["core"])
        self.assertTrue(result["android"])

    def test_core_runner_companion_is_classified_as_core_and_android(self):
        result = classify_paths(["app/src/main/java/org/openleaf/reader/ReaderPaging.java"])
        self.assertTrue(result["core"])
        self.assertTrue(result["android"])

    def test_react_native_change_runs_rn_and_android(self):
        result = classify_paths(["rn-shell/src/screens/MediaScreen.tsx"])
        self.assertEqual(result["mode"], "rn+android")
        self.assertTrue(result["rn"])
        self.assertTrue(result["android"])

    def test_native_rn_bootstrap_and_build_configuration(self):
        for path, mode in [("app/src/main/cpp/rn/OnLoad.cpp", "rn+android"),
                           ("app/src/main/cpp/rn/CMakeLists.txt", "full"),
                           ("app/src/main/cpp/options.cmake", "full"),
                           ("app/src/main/cpp/other.cpp", "android")]:
            with self.subTest(path=path):
                self.assertEqual(classify_paths([path])["mode"], mode)

    def test_android_resource_change_runs_android(self):
        result = classify_paths(["app/src/main/res/values/styles.xml"])
        self.assertEqual(result["mode"], "android")
        self.assertFalse(result["rn"])
        self.assertTrue(result["android"])

    def test_workflow_and_dependency_changes_run_everything(self):
        for path in (".github/workflows/android.yml", "package-lock.json", "app/build.gradle"):
            with self.subTest(path=path):
                result = classify_paths([path])
                self.assertEqual(result["mode"], "full")
                self.assertTrue(result["core"])
                self.assertTrue(result["rn"])
                self.assertTrue(result["android"])

    def test_unknown_path_runs_everything(self):
        result = classify_paths(["new-root-tool.bin"])
        self.assertEqual(result["mode"], "full")
        self.assertTrue(result["full"])

    def test_docs_only_change_skips_heavy_jobs(self):
        result = classify_paths(["README.md", "docs/architecture/overview.md"])
        self.assertEqual(result["mode"], "docs")
        self.assertFalse(result["archive"])
        self.assertFalse(result["core"])
        self.assertFalse(result["rn"])
        self.assertFalse(result["android"])

    def test_mixed_known_and_unknown_paths_run_everything(self):
        result = classify_paths(["core-tests/NewParserTest.java", "new-root-tool.bin"])
        self.assertEqual(result["mode"], "full")

    def test_git_status_parser_keeps_deleted_and_renamed_paths(self):
        raw = (
            b"A\0new file.txt\0"
            b"D\0deleted.txt\0"
            b"R100\0old name.txt\0new name.txt\0"
            + b"M\0renamed.md\0"
        )
        self.assertEqual(
            parse_name_status_z(raw),
            ["new file.txt", "deleted.txt", "old name.txt", "new name.txt", "renamed.md"],
        )

    def test_empty_diff_fails_closed(self):
        result = classify_paths([])
        self.assertEqual(result["mode"], "full")

    def test_cross_layer_and_unclassified_app_changes_run_everything(self):
        for path in ("app/src/main/AndroidManifest.xml", "app/libs/re2j-1.8.jar",
                     "app/src/main/java/org/openleaf/reader/RnShellActivity.kt",
                     "app/src/main/java/org/openleaf/reader/NotePackage.java",
                     "app/unknown", "validation/run-core-tests.py", "rn-shell/package-lock.json"):
            with self.subTest(path=path):
                self.assertEqual(classify_paths([path])["mode"], "full")

    def test_mixed_changes_take_union(self):
        paths = ["docs/说明.md", "core-tests/OneTest.java", "app/src/main/res/values/strings.xml"]
        self.assertEqual(classify_paths(paths)["mode"], "core+android")
        self.assertEqual(classify_paths(paths + ["rn-shell/index.js"])["mode"], "full")
        self.assertEqual(classify_paths(["app/src/main/assets/index.android.bundle"])["mode"], "rn+android")

    def test_ambiguous_paths_or_broken_diff_cannot_be_docs_only(self):
        for paths in (["docs/../a.md"], ["docs\\a.md"], ["README.md", None], "a.md"):
            self.assertEqual(classify_paths(paths)["mode"], "full")
        for data in (b"R100\0a.md\0", b"D\0a.md", b"Z\0a.md\0", b"A\0a.md\0\0"):
            with self.assertRaises(ValueError):
                parse_name_status_z(data)


class GitSelectionTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name)
        self.git("init", "-q")

    def git(self, *args):
        return subprocess.check_output([
            "git", "-c", "user.email=ci@example.invalid", "-c", "user.name=CI",
            "-c", "commit.gpgsign=false", "-C", str(self.repo), *args,
        ], encoding="utf-8").strip()

    def commit(self, changes):
        for path, content in changes.items():
            file = self.repo / path
            if content is None:
                file.unlink()
            else:
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text(content, encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-qm", "fixture")
        return self.git("rev-parse", "HEAD")

    def test_add_modify_delete_and_rename_across_layers(self):
        start = self.commit({"core-tests/OldTest.java": "move me", "README.md": "first",
                             "app/src/main/res/raw/old.txt": "delete"})
        end = self.commit({"core-tests/OldTest.java": None, "rn-shell/新 文件.ts": "move me",
                           "README.md": "updated", "docs/new.md": "add",
                           "app/src/main/res/raw/old.txt": None})
        paths, error = collect_changed_paths("push", start, end, self.repo)
        self.assertIsNone(error)
        self.assertCountEqual(paths, ["README.md", "docs/new.md", "core-tests/OldTest.java",
                                      "rn-shell/新 文件.ts", "app/src/main/res/raw/old.txt"])
        self.assertEqual(classify_paths(paths)["mode"], "full")

    def test_pull_request_excludes_changes_only_on_base_branch(self):
        common = self.commit({"README.md": "baseline"})
        base = self.commit({"package.json": "{}"})
        self.git("checkout", "-q", "--detach", common)
        head = self.commit({"docs/guide.md": "guide"})
        paths, error = collect_changed_paths("pull_request", base, head, self.repo)
        self.assertIsNone(error)
        self.assertEqual(paths, ["docs/guide.md"])
        self.assertEqual(classify_paths(collect_changed_paths("push", base, head, self.repo)[0])["mode"], "full")

    def test_missing_commit_invalid_sha_and_untrusted_event_select_full(self):
        head = self.commit({"README.md": "baseline"})
        for event, base in (("push", ""), ("push", "0" * 40), ("push", "HEAD"),
                            ("pull_request", "f" * 40), ("workflow_dispatch", head), ("schedule", head)):
            with self.subTest(event=event, base=base):
                paths, error = collect_changed_paths(event, base, head, self.repo)
                self.assertIsNone(paths)
                self.assertTrue(error)
        self.assertEqual(collect_changed_paths("push", head, head, self.repo), ([], None))

    def test_shadow_records_docs_but_exports_full_to_actions(self):
        start = self.commit({"README.md": "one"})
        end = self.commit({"README.md": "two"})
        output, evidence = self.repo / "output", self.repo / "result.json"
        subprocess.run([sys.executable, str(Path(__file__).with_name("classify_change_types.py")),
                        "--event", "push", "--base", start, "--head", end, "--repo", str(self.repo),
                        "--shadow", "--github-output", str(output), "--evidence", str(evidence)],
                       check=True, stdout=subprocess.PIPE, env={**os.environ, "GITHUB_STEP_SUMMARY": ""})
        self.assertEqual(output.read_text(), "mode=full\n")
        self.assertEqual(json.loads(evidence.read_text(encoding="utf-8"))["proposedMode"], "docs")

    def test_archive_reduction_requires_only_add_or_modify(self):
        """用真实 Git 状态证明纯归档新增、修改可以减量，改名和删除不能。"""
        first = self.commit({"README.md": "base"})
        add = self.commit({"报告/说明.md": "one", "validation/evidence/a.json": "{}"})
        edit = self.commit({"报告/说明.md": "two"})
        rename = self.commit({"报告/说明.md": None, "交接/新.md": "two"})
        delete = self.commit({"交接/新.md": None})
        for a, b, mode in [(first, add, "docs"), (add, edit, "docs"),
                           (edit, rename, "full"), (rename, delete, "full")]:
            self.assertEqual(classify_git("push", a, b, self.repo)["mode"], mode)
        self.assertTrue(classify_git("push", first, add, self.repo)["archive"])
        self.assertFalse(classify_git("push", edit, rename, self.repo)["archive"])
        self.assertEqual(classify_git("pull_request", first, add, self.repo)["mode"], "docs")
        self.assertEqual(classify_paths(["报告/说明.md"])["mode"], "full")
        for extra in ["rn-shell/index.js", "报告/x.png", "other.md", "other/x.json", "core-tests/X.java"]:
            self.assertEqual(classify_paths(["交接/a.md", extra], archive_allowed=True)["mode"], "full")

    def test_archive_validation_rejects_missing_or_invalid_inputs(self):
        """原始日志允许离线保存，仓库引用、结果枚举和路径边界仍须真实有效。"""
        path = "validation/evidence/a.json"
        md = "报告/检查.md"
        doc = {"schemaVersion": 1, "date": "2026-12-28", "workspace": {}, "release": {},
               "change": {"goal": "目标"}, "checks": [{"id": "A", "name": "检查", "status": "BLOCKED",
                                                     "evidence": ["build/run/e.log"]}]}
        self.commit({path: json.dumps(doc), md: "[证据](../validation/evidence/a.json)"})
        check_archive(self.repo, [path, md])
        for text in ["", "[链接](missing.md)", "![图](../../bad.png)", "[x]: ../missing.md"]:
            (self.repo / md).write_text(text, encoding="utf-8")
            with self.assertRaises(ValueError):
                check_archive(self.repo, [md])
        for text in ["{", "{}", json.dumps(doc).replace("BLOCKED", "MAYBE"),
                     json.dumps({**doc, "schemaVersion": True}),
                     json.dumps({**doc, "schemaVersion": 1.0}),
                     json.dumps(doc).replace("build/run/e.log", "missing.txt")]:
            (self.repo / path).write_text(text, encoding="utf-8")
            with self.assertRaises(ValueError):
                check_archive(self.repo, [path])

    def test_archive_rejects_ambiguous_results_and_invalid_device_references(self):
        """结果不能被重复键覆盖；仅在提供同包设备证据时核验其仓库相对路径。"""
        path = "validation/evidence/ci.json"
        doc = {"schemaVersion": 1, "date": "2026-12-28", "workspace": {}, "release": {},
               "change": {"goal": "核对候选"}, "checks": [{"id": "C", "name": "检查", "status": "PASS"}]}
        self.commit({"device.txt": "fixture"})
        for ref in ("", "device.txt", "build/run/device.xml"):
            doc["candidate"] = {"samePackageDeviceEvidence": ref}
            self.commit({path: json.dumps(doc)})
            check_archive(self.repo, [path])
        text = json.dumps(doc)
        invalid = [text.replace('"status": "PASS"', '"status": "FAIL", "status": "PASS"'),
                   *(text.replace('"workspace": {}', '"workspace": {"count": ' + value + '}')
                     for value in ("NaN", "Infinity", "-Infinity")),
                   *(json.dumps({**doc, "candidate": {"samePackageDeviceEvidence": ref}})
                     for ref in ("../outside.txt", "missing.txt", ".", "validation",
                                 "build", "build/run/", "build/run/.", "build/run/sub/..", 42))]
        for case in invalid:
            (self.repo / path).write_text(case, encoding="utf-8")
            with self.subTest(case=case), self.assertRaisesRegex(ValueError, "ci.json"):
                check_archive(self.repo, [path])

    def test_fenced_examples_are_not_links_but_following_prose_is_checked(self):
        """示例里的相对路径无需存在，短围栏或不同字符不应提前结束代码块。"""
        path = "交接/example.md"
        for fence in ("~~~", "````"):
            example = f"  {fence}md\n```\n[示例](missing.md)\n  {fence}\n"
            self.commit({path: example + "[正文](example.md)"})
            check_archive(self.repo, [path])
            (self.repo / path).write_text(example + "[正文](bad.md)", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "bad.md"):
                check_archive(self.repo, [path])

    def test_archive_json_uses_the_same_suffix_rule_in_shadow_and_normal_runs(self):
        """真实差异中混合大小写的损坏台账在减量、影子全量两条路径都须阻断。"""
        start = self.commit({"README.md": "base"})
        path = "validation/evidence/broken.JsOn"
        end = self.commit({path: "{"})
        script = Path(__file__).with_name("classify_change_types.py")
        for flags, mode in (([], "docs"), (["--shadow"], "full")):
            evidence = self.repo / "classification.json"
            subprocess.run([sys.executable, str(script), "--event", "pull_request",
                            "--base", start, "--head", end, "--repo", str(self.repo),
                            "--evidence", str(evidence), *flags], check=True, stdout=subprocess.PIPE,
                           env={**os.environ, "GITHUB_OUTPUT": "", "GITHUB_STEP_SUMMARY": "",
                                "OPENLEAF_GATE_SHADOW": ""})
            selection = json.loads(evidence.read_text(encoding="utf-8"))
            self.assertEqual(selection["mode"], mode)
            self.assertTrue(selection["archive"])
            with self.subTest(mode=mode), self.assertRaisesRegex(ValueError, "broken.JsOn"):
                check_archive(self.repo, selection["paths"])


class RequiredChecksTests(unittest.TestCase):
    def results(self, mode, core="success", app="success", rn="success"):
        return {"classify": {"result": "success", "outputs": {
                    "mode": mode, "self_test": "success", "archive": "success", "classification_upload": "success"}},
                "core": {"result": core, "outputs": {"tests": core, "core_upload": core}},
                "app": {"result": app, "outputs": {"rn": rn, "gradle": app, "android_test": app,
                                                 "bundle": app, "apk_upload": app}}}

    def test_classification_evidence_is_required_even_for_docs(self):
        """归档脚本负责判断是否适用；文档模式也不能跳过自测和分类产物。"""
        for mode in ("docs", "full"):
            for step in ("self_test", "archive", "classification_upload"):
                for outcome in ("failure", "skipped", "cancelled", "", None):
                    needs = self.results("docs", "skipped", "skipped") if mode == "docs" else self.results("full")
                    outputs = needs["classify"]["outputs"]
                    if outcome is None:
                        del outputs[step]
                    else:
                        outputs[step] = outcome
                    with self.subTest(mode=mode, step=step, outcome=outcome), self.assertRaisesRegex(ValueError, step):
                        enforce(needs)

    def test_android_test_compile_must_succeed_in_every_android_mode(self):
        """即使应用任务整体成功，也不能掩盖编译步骤失败、缺失或被跳过。"""
        for mode in ("android", "core+android", "rn+android", "full"):
            needs = self.results(mode, core="success" if mode in ("core+android", "full") else "skipped",
                                 rn="success" if mode in ("rn+android", "full") else "skipped")
            self.assertEqual(enforce(needs), mode)
            for value in ("failure", "skipped", "cancelled", None):
                outputs = needs["app"]["outputs"]
                if value is None:
                    del outputs["android_test"]
                else:
                    outputs["android_test"] = value
                with self.subTest(mode=mode, outcome=value), self.assertRaisesRegex(ValueError, "android_test"):
                    enforce(needs)

    def test_only_planned_skips_are_allowed(self):
        for args in [("docs", "skipped", "skipped"), ("core", "success", "skipped"),
                     ("android", "skipped", "success", "skipped"), ("rn+android", "skipped"),
                     ("core+android", "success", "success", "skipped"), ("full",)]:
            self.assertEqual(enforce(self.results(*args)), args[0])

    def test_classification_failure_or_invalid_output_blocks_even_with_green_jobs(self):
        for mode in ["", None, "unknown", "rn", "DOCS"]:
            with self.assertRaises(ValueError):
                enforce(self.results(mode))
        needs = self.results("full")
        del needs["classify"]["outputs"]["mode"]
        with self.assertRaises(ValueError):
            enforce(needs)
        for result in ("failure", "cancelled", "skipped"):
            needs = self.results("full")
            needs["classify"]["result"] = result
            with self.assertRaises(ValueError):
                enforce(needs)

    def test_failed_cancelled_or_unexpectedly_skipped_jobs_block(self):
        for job in ("core", "app"):
            for result in ("failure", "cancelled", "skipped", ""):
                needs = self.results("full")
                needs[job]["result"] = result
                with self.assertRaises(ValueError):
                    enforce(needs)

    def test_successful_job_cannot_hide_missing_or_skipped_required_step(self):
        """即使作业显示成功，缺少源码比对或必需产物也不能放行。"""
        for job, step in (("core", "tests"), ("core", "core_upload"), ("app", "rn"),
                          ("app", "bundle"), ("app", "gradle"), ("app", "apk_upload")):
            needs = self.results("full")
            needs[job]["outputs"][step] = "skipped"
            with self.assertRaises(ValueError):
                enforce(needs)
            del needs[job]["outputs"][step]
            with self.assertRaises(ValueError):
                enforce(needs)


if __name__ == "__main__":
    unittest.main()
