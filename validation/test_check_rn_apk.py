"""文件名：test_check_rn_apk.py
模块：Android 构建验收。职责：用临时 ZIP 验证按需验库和 JS 一致性，避免依赖历史 APK。
"""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

spec = importlib.util.spec_from_file_location("apk", Path(__file__).with_name("check-rn-apk.py"))
apk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(apk)


class ApkChecks(unittest.TestCase):
    """合成包仅用于验证检查器；真实 JNI 加载仍需设备证据。"""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        apk.ROOT = self.root = Path(tmp.name)
        bundle = self.root / "app/src/main/assets/index.android.bundle"
        bundle.parent.mkdir(parents=True)
        bundle.write_bytes(b"current")
        (self.root / "output-metadata.json").write_text(json.dumps({
            "elements": [{"filters": [], "outputFile": "fixture.apk"}]
        }), encoding="utf-8")

    def pack(self, *, mobi=None, extra=False, bundle=b"current"):
        with ZipFile(self.root / "fixture.apk", "w") as archive:
            archive.writestr("assets/index.android.bundle", bundle)
            for name in apk.LIBRARIES:
                archive.writestr("lib/x86_64/" + name, b"runtime")
            if mobi is not None:
                archive.writestr("lib/x86_64/libopenleafmobi.so", mobi)
            if extra:
                archive.writestr("lib/x86/libopenleafmobi.so", b"other")

    def test_mobi_is_required_only_for_smoke(self):
        self.pack()
        apk.check(self.root, ["x86_64"])
        for data, message in [(None, "missing"), (b"", "empty")]:
            with self.subTest(message=message):
                self.pack(mobi=data)
                with self.assertRaisesRegex(ValueError, message + " lib/x86_64/libopenleafmobi.so"):
                    apk.check(self.root, ["x86_64"], require_mobi=True)
        self.pack(mobi=b"mobi")
        apk.check(self.root, ["x86_64"], require_mobi=True)

    def test_other_abi_is_not_allowed(self):
        self.pack(mobi=b"mobi", extra=True)
        with self.assertRaisesRegex(ValueError, "unexpected ABI"):
            apk.check(self.root, ["x86_64"], require_mobi=True)

    def test_stale_packaged_bundle_is_rejected(self):
        self.pack(mobi=b"mobi", bundle=b"stale")
        with self.assertRaisesRegex(ValueError, "stale JS bundle"):
            apk.check(self.root, ["x86_64"], require_mobi=True)
