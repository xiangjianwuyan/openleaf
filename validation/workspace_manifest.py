#!/usr/bin/env python3
"""文件名：workspace_manifest.py
模块：OpenLeaf 本地 QA。职责：登记构建和测试输入，核验隔离工作树，关联本轮产物。
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import platform
import re
import subprocess
import sys


ROOT_INPUTS = {
    "build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat",
    "package.json", "package-lock.json", "babel.config.js", "metro.config.js", "tsconfig.json",
}
INPUT_DIRS = {"app", "core-tests", "gradle", "qa-fixtures", "rn-shell", "validation"}
BUNDLE = "app/src/main/assets/index.android.bundle"


def is_input(name: str) -> bool:
    """只登记工程输入。历史台账、机器配置和原生编译中间件不参与快照。"""
    path = PurePosixPath(name)
    if len(path.parts) == 1:
        return name in ROOT_INPUTS
    if path.parts[0] not in INPUT_DIRS or name.startswith("app/src/main/obj/"):
        return False
    if set(path.parts) & {"build", "node_modules", "__pycache__", ".cxx", ".gradle", ".kotlin"}:
        return False
    if path.parts[0] == "validation" and len(path.parts) > 2 and path.parts[1] != "fixtures":
        return False
    leaf = path.name.lower()
    return not (
        leaf.startswith(".env") or leaf in {"local.properties", "keystore.properties", ".npmrc"}
        or leaf.endswith((".keystore", ".jks", ".pem", ".key", ".p12", ".log", ".pyc", ".class", ".bak", "-bak"))
    )


def digest(path: Path) -> str:
    """分块读取，避免大资源、预编译库或 APK 整体驻留内存。"""
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def git(root: Path, *args: str) -> bytes:
    """由 Git 提供路径边界，保留非 ASCII 文件名，避免读取缓存配置内容。"""
    return subprocess.check_output(["git", "--no-optional-locks", "-C", str(root), *args])


def snapshot(root: Path) -> dict:
    """以 HEAD 和源文件实际字节标识快照；时间、机器、暂存状态不参与摘要。"""
    root = root.resolve()
    head = git(root, "rev-parse", "--verify", "HEAD").decode().strip()

    def names(*args):
        return {p for p in git(root, *args, "-z").decode("utf-8").split("\0") if p and is_input(p)}

    base = names("ls-tree", "-r", "--name-only", head)
    tracked = names("ls-files", "--cached")
    others = names("ls-files", "--others", "--exclude-standard")
    modified = names("diff", "--name-only", "--no-renames", "--no-ext-diff", head)
    files = {}
    for name in sorted(base | tracked | others):
        path = root / name
        if path.is_symlink() or not path.resolve().is_relative_to(root):
            raise ValueError(f"输入包含链接或越界路径：{name}")
        if not path.is_file():
            if name not in base or path.exists():
                raise ValueError(f"无法读取输入：{name}")
            files[name] = {"status": "deleted", "sha256": None}
            continue
        status = "added" if name not in base else "modified" if name in modified else "unchanged"
        files[name] = {"status": status, "sha256": digest(path), "untracked": name in others}
    identity = [head, [(name, info["sha256"]) for name, info in files.items()]]
    snapshot_id = hashlib.sha256(json.dumps(identity, separators=(",", ":")).encode()).hexdigest()
    return {"head": head, "snapshotId": snapshot_id, "files": files,
            "bundleSha256": files.get(BUNDLE, {}).get("sha256")}


def verify(expected: dict, root: Path, label: str) -> None:
    """先比较记录的身份，再给出首批不同的相对路径，绝不打印文件内容。"""
    actual = snapshot(root)
    if actual["head"] != expected["head"]:
        raise ValueError(f"{label} HEAD 已改变")
    files = actual["files"]
    original = expected["files"]
    changed = [p for p in sorted(files.keys() | original.keys())
               if p not in files or p not in original or files[p]["sha256"] != original[p]["sha256"]]
    if changed or actual["snapshotId"] != expected["snapshotId"]:
        raise ValueError(f"{label}与原始快照不一致（{len(changed)} 项）：{', '.join(changed[:8])}")


def copy_untracked(root: Path, stage: Path, manifest: dict) -> int:
    """只复制有原始摘要的未跟踪输入，避免 PowerShell 转码、遗漏或复制无关文件。"""
    import shutil

    count = 0
    for name, info in manifest["files"].items():
        if not info.get("untracked"):
            continue
        src, dst = root / name, stage / name
        if (not is_input(name) or not src.resolve().is_relative_to(root)
                or not dst.resolve().is_relative_to(stage) or src.is_symlink() or dst.is_symlink()):
            raise ValueError(f"复制路径越界或包含链接：{name}")
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)
        count += 1
    return count


def environment(root: Path) -> dict:
    """只记版本号，区分 Wrapper 固定的版本与本机实际可见的工具。"""
    def version(file: Path, pattern: str) -> str:
        if not file.is_file():
            return ""
        match = re.search(pattern, file.read_text(encoding="utf-8"), re.MULTILINE)
        return match[1] if match else ""

    java = Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None
    return {
        "python": platform.python_version(),
        "git": git(root, "--version").decode().strip(),
        "jdk": version(java / "release", r'^JAVA_VERSION="([\d.]+)"') if java else "",
        "gradleWrapper": version(root / "gradle/wrapper/gradle-wrapper.properties",
                                 r"gradle-([\d.]+)-(?:bin|all)\.zip"),
        "androidCompileSdk": version(root / "app/build.gradle", r"^\s*compileSdk\s+(\d+)"),
        "node": node_version(),
    }


def node_version() -> str:
    """未安装 Node 时清单仍可用于纯 JVM 验证。"""
    try:
        output = subprocess.check_output(["node", "--version"], text=True, timeout=10).strip()
        return output if re.fullmatch(r"v[\d.]+", output) else ""
    except (OSError, subprocess.SubprocessError):
        return ""


def record_apks(stage: Path) -> list[dict]:
    """仅登记本次全新暂存区的调试应用与测试 APK，不向证据目录复制安装包。"""
    folder = stage / "app/build/outputs/apk"
    artifacts = []
    for path in sorted(folder.rglob("*.apk")):
        if not path.resolve().is_relative_to(stage):
            raise ValueError("APK 路径越界")
        artifacts.append({"path": path.relative_to(stage).as_posix(), "bytes": path.stat().st_size,
                          "sha256": digest(path)})
    if not artifacts:
        raise ValueError("未找到 QA APK，不能登记构建成功")
    return artifacts


def main() -> int:
    """按运行名关联采集、暂存核对与构建产物；只写工程 build/ 下的专用清单。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["capture", "stage", "verify", "artifacts"])
    parser.add_argument("--run", required=True)
    parser.add_argument("--abi", choices=["x86_64", "arm64-v8a", "armeabi-v7a", "x86"])
    parser.add_argument("--stage", type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,95}", args.run):
        parser.error("运行名必须是单个 ASCII 目录名")
    folder = root / "build" / args.run
    if folder.resolve() != folder:
        parser.error("清单目录不能是链接")
    path = folder / "workspace-manifest.json"
    if args.action == "capture":
        doc = {"schemaVersion": 1, "snapshotAt": dt.datetime.now().astimezone().isoformat(),
               **snapshot(root), "targetAbi": args.abi, "environment": environment(root), "artifacts": []}
        folder.mkdir(parents=True, exist_ok=True)
        with path.open("x", encoding="utf-8") as stream:
            json.dump(doc, stream, ensure_ascii=False, indent=2)
    else:
        if path.is_symlink():
            parser.error("清单不能是链接")
        doc = json.loads(path.read_text(encoding="utf-8"))
        stage = args.stage.resolve() if args.stage else None
        if args.action in {"stage", "artifacts"} and (not stage or stage == root):
            parser.error("需要独立 QA 工作树")
        if args.abi and args.abi != doc["targetAbi"]:
            parser.error("目标 ABI 与采集记录不同")
        if args.action == "stage":
            if not (stage / ".git").is_file() or git(stage, "rev-parse", "HEAD").decode().strip() != doc["head"]:
                parser.error("暂存目录必须是同一基线的独立 Git worktree")
            print(f"untracked inputs copied: {copy_untracked(root, stage, doc)}")
        if stage:
            verify(doc, stage, "暂存区")
        verify(doc, root, "工作树")
        if args.action == "artifacts":
            doc["artifacts"] = record_apks(stage)
            doc["checkedAt"] = dt.datetime.now().astimezone().isoformat()
            tmp = path.with_suffix(".tmp")
            with tmp.open("x", encoding="utf-8") as stream:
                json.dump(doc, stream, ensure_ascii=False, indent=2)
            tmp.replace(path)
    print(f"{args.action} OK: {len(doc['files'])} inputs; snapshot={doc['snapshotId'][:16]}; "
          f"artifacts={len(doc['artifacts'])}; build/{args.run}/{path.name}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(f"工作树清单检查失败：{error}")
