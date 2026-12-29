"""文件名：check_rn_bundle.py
模块：RN 构建验收。职责：从当前源码独立打包，比对构建输入，绝不覆盖待校验的 bundle。
"""

from pathlib import Path
import os
import subprocess
import sys
import tempfile

from workspace_manifest import BUNDLE, digest


def check(root: Path) -> None:
    """复用 npm 定义的入口和打包模式；两项输出都定向到本轮空目录，避免读到旧产物。"""
    source = root / BUNDLE
    if not source.is_file() or not source.stat().st_size:
        raise ValueError(f"Missing or empty bundle: {BUNDLE}")
    expected = digest(source)
    build = root / "build"
    build.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="rn-verify-", dir=build) as folder:
        rebuilt = Path(folder) / source.name
        npm = "npm.cmd" if os.name == "nt" else "npm"
        subprocess.run([
            npm, "run", "bundle:android", "--", "--bundle-output", str(rebuilt),
            "--assets-dest", str(Path(folder) / "res"), "--max-workers", "2",
        ], cwd=root, check=True)
        actual = digest(rebuilt)
        if digest(source) != expected:
            raise ValueError(f"Input changed during bundling: {BUNDLE}")
        if actual != expected:
            raise ValueError(f"Stale JS bundle: input={expected}, rebuilt={actual}. "
                             "Run npm run bundle:android and review the resulting changes.")
        print(f"RN bundle OK: input=rebuilt={actual}")


if __name__ == "__main__":
    try:
        check(Path(__file__).resolve().parents[1])
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(f"RN bundle check failed: {error}")
