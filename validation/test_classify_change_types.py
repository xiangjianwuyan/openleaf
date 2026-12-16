import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from validation.classify_change_types import classify_paths, collect_changed_paths, parse_name_status_z
from validation.require_checks import enforce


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


class RequiredChecksTests(unittest.TestCase):
    def results(self, mode, core="success", app="success", rn="success"):
        return {"classify": {"result": "success", "outputs": {"mode": mode}},
                "core": {"result": core, "outputs": {"tests": core}},
                "app": {"result": app, "outputs": {"rn": rn, "gradle": app}}}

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
        for job, step in (("core", "tests"), ("app", "rn"), ("app", "gradle")):
            needs = self.results("full")
            needs[job]["outputs"][step] = "skipped"
            with self.assertRaises(ValueError):
                enforce(needs)
            del needs[job]["outputs"][step]
            with self.assertRaises(ValueError):
                enforce(needs)


if __name__ == "__main__":
    unittest.main()
