"""文件名：test_workspace_manifest.py
模块：OpenLeaf QA 测试。职责：在隔离 Git 样本中验证输入身份、暂存差异与产物登记。
"""

from pathlib import Path
import subprocess
import tempfile
import unittest

from workspace_manifest import copy_untracked, digest, record_apks, snapshot, verify


class WorkspaceManifestTests(unittest.TestCase):
    """每个样本使用自己的基线提交和暂存区，不读取个人 Git 配置中的身份。"""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve() / "source"
        self.root.mkdir()
        self.stage = self.root.parent / "stage"
        self.git("init", "-q")
        self.write("app/src/main/a.java", b"original")
        self.write("core-tests/OldTest.java", b"remove")
        self.write("app/src/main/assets/index.android.bundle", b"js")
        self.git("add", ".")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "baseline")
        self.git("worktree", "add", "--detach", "-q", str(self.stage), "HEAD")

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.root), *args], check=True)

    def write(self, name, content, root=None):
        path = (root or self.root) / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)
        return path

    def test_identity_tracks_bytes_and_deletion_not_staging_or_cache(self):
        """新增、修改、删除需要绑定实际内容；暂存操作和日志变化不改变身份。"""
        original = snapshot(self.root)
        self.write("app/src/main/a.java", b"new")
        (self.root / "core-tests/OldTest.java").unlink()
        name = "core-tests/本地 样本Test.java"
        self.write(name, b"test")
        actual = snapshot(self.root)
        self.assertNotEqual(original["snapshotId"], actual["snapshotId"])
        self.assertEqual(actual["files"][name]["status"], "added")
        self.assertEqual(actual["files"]["app/src/main/a.java"]["status"], "modified")
        self.assertEqual(actual["files"]["core-tests/OldTest.java"]["status"], "deleted")
        self.assertEqual(actual["bundleSha256"], digest(self.root / "app/src/main/assets/index.android.bundle"))
        self.git("add", "-A")
        for path in ["build/run/workspace-manifest.json", "app/build/a", "app/src/main/obj/b.o",
                     "validation/evidence/previous.json", "validation/__pycache__/c.pyc",
                     "app/local.properties", "app/.env.local", ".gradle-task-home/cache"]:
            self.write(path, b"ignore")
        verify(actual, self.root, "source")
        self.write(name, b"changed after staging")
        with self.assertRaisesRegex(ValueError, "本地 样本"):
            verify(actual, self.root, "source")

    def test_missing_extra_and_changed_during_copy(self):
        """复制后的暂存区和原目录都要比对原始清单，不能只互相比对。"""
        name = "app/src/main/新增 文件.java"
        self.write(name, b"first")
        expected = snapshot(self.root)
        with self.assertRaisesRegex(ValueError, "新增 文件"):
            verify(expected, self.stage, "stage")
        self.assertEqual(copy_untracked(self.root, self.stage, expected), 1)
        verify(expected, self.stage, "stage")
        self.write("rn-shell/extra.ts", b"extra", self.stage)
        with self.assertRaisesRegex(ValueError, "extra.ts"):
            verify(expected, self.stage, "stage")
        (self.stage / "rn-shell/extra.ts").unlink()
        for root in (self.stage, self.root):
            self.write(name, b"second", root)
            with self.assertRaisesRegex(ValueError, "新增 文件"):
                verify(expected, root, "changed")

    def test_artifacts_are_separate_from_source_identity(self):
        """用合成字节验证摘要，缺包不能变成成功记录。"""
        original = snapshot(self.stage)
        with self.assertRaisesRegex(ValueError, "APK"):
            record_apks(self.stage)
        path = self.write("app/build/outputs/apk/debug/sample.apk", b"fixture", self.stage)
        entry, = record_apks(self.stage)
        self.assertEqual(entry["sha256"], digest(path))
        self.assertEqual(entry["bytes"], 7)
        verify(original, self.stage, "stage")


if __name__ == "__main__":
    unittest.main()
