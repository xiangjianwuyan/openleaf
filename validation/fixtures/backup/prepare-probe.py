"""文件名：prepare-probe.py；模块：备份验收；职责：生成隔离的 AndroidTest 工程和可重放的悬挂统计夹具。"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
from zipfile import ZipFile, ZipInfo


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode()


def fixture(source, assets, version):
    # 历史版本号只用于检查分派。全部内容出自仓库合成包，不能代表历史客户端导出。
    name = f"historical-v{version}-synthetic.zip" if version in (4, 5) else "current-v6-valid.zip"
    with ZipFile(source / "validation/fixtures/backup" / name) as z:
        parts = {n: z.read(n) for n in z.namelist()}
    stats = "data/reading_time.json"
    table = json.loads(parts[stats])
    for suffix in ("a", "b"):
        table["rows"].append(dict(table["rows"][0], book_id="deleted-" + suffix))
    parts[stats] = encode(table)
    # 只改变待测变量，避免把更早的摘要校验失败当作外键过滤。
    manifest = json.loads(parts["manifest.json"])
    manifest["schemaVersion"] = version
    entry = next(e for e in manifest["entries"] if e["path"] == stats)
    entry.update(sha256=hashlib.sha256(parts[stats]).hexdigest(), size=len(parts[stats]))
    parts["manifest.json"] = encode(manifest)
    with ZipFile(assets / f"v{version}.zip", "w") as target:
        for n, data in parts.items():
            target.writestr(ZipInfo(n), data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default=".", type=Path)
    parser.add_argument("--name", default="backup-ai-probe")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[3]
    build = (root / "build").resolve()
    work = (build / args.name).resolve()
    if work.parent != build:
        parser.error("请指定 build 下的新目录名")
    work.mkdir(parents=True, exist_ok=False)
    for path in ("app/src", "app/libs", "app/build.gradle", "gradle", "build.gradle",
                 "gradle.properties", "gradlew.bat", "gradlew", "settings.gradle"):
        original = args.source / path
        if original.is_dir():
            shutil.copytree(original, work / path)
        else:
            shutil.copy2(original, work / path)
    tests = work / "app/src/androidTest"
    shutil.copy2(Path(__file__).with_name("BackupAiProbe.java"), tests / "java/org/openleaf/reader")
    xml = tests / "AndroidManifest.xml"
    registration = ('<instrumentation android:name="org.openleaf.reader.BackupAiProbe" '
                    'android:targetPackage="org.openleaf.reader.localreaderqa" />')
    xml.write_text(xml.read_text(encoding="utf-8").replace("</manifest>", registration + "\n</manifest>"),
                   encoding="utf-8")
    assets = tests / "assets"
    assets.mkdir(exist_ok=True)
    for version in range(-1, 8):
        fixture(args.source, assets, version)
    print(work)


if __name__ == "__main__":
    main()
