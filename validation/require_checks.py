#!/usr/bin/env python3
"""文件名：require_checks.py。模块：主线 CI。职责：核对分类、归档和 JVM / Android 必跑步骤。"""

import json
import os


def enforce(needs):
    """只允许文档计划跳过整组构建；影子模式和未知变更必须执行全部主线检查。"""
    classification = needs["classify"]
    selection = classification["outputs"]
    if classification["result"] != "success":
        raise ValueError("Classification did not succeed")
    # 作业成功不代表每一步都执行了。文档计划也要留下分类产物，才能复核跳过依据。
    for step in ("self_test", "archive", "classification_upload"):
        if selection.get(step) != "success":
            raise ValueError(f"Missing or unsuccessful required step: {step}")
    mode = selection.get("mode")
    if mode not in {"full", "docs"}:
        raise ValueError(f"Missing or invalid mode: {mode!r}")
    build = needs["build"]
    expected = "success" if mode == "full" else "skipped"
    if build["result"] != expected:
        raise ValueError(f"{mode}: expected build={expected}, got {build['result']!r}")
    if mode == "full":
        for step in ("parser", "features", "android_test", "gradle", "apk_upload"):
            if build["outputs"].get(step) != "success":
                raise ValueError(f"Missing or unsuccessful required step: {step}")
    return mode


if __name__ == "__main__":
    print("Required checks passed for", enforce(json.loads(os.environ["CHECK_RESULTS"])))
