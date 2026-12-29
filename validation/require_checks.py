#!/usr/bin/env python3
"""文件名：require_checks.py。模块：CI。职责：逐项核对任务结果，拒绝未计划的跳过。"""

import json
import os


def enforce(needs):
    classification = needs["classify"]
    if classification["result"] != "success":
        raise ValueError("Classification or its self-tests did not succeed")
    # 即使无需构建，仍须通过自测、明确判断归档是否适用，并保留本次分类依据。
    selection = classification["outputs"]
    for step in ("self_test", "archive", "classification_upload"):
        if selection.get(step) != "success":
            raise ValueError(f"Missing or unsuccessful required step: {step}")
    mode = selection.get("mode")
    if mode not in {"docs", "core", "android", "core+android", "rn+android", "full"}:
        raise ValueError(f"Missing or invalid check selection: {mode!r}")

    core = mode in {"core", "core+android", "full"}
    android = mode not in {"docs", "core"}
    rn = mode in {"rn+android", "full"}
    for job, enabled in (("core", core), ("app", android)):
        expected = "success" if enabled else "skipped"
        actual = needs[job]["result"]
        if actual != expected:
            raise ValueError(f"{mode}: expected {job}={expected}, got {actual!r}")

    if core:
        for step in ("tests", "core_upload"):
            if needs["core"]["outputs"].get(step) != "success":
                raise ValueError(f"Missing or unsuccessful required step: {step}")
    if android:
        outcomes = needs["app"]["outputs"]
        # 应用 APK 构建成功并不证明设备测试源码能编译，二者独立核对。
        for step, expected in (("rn", "success" if rn else "skipped"), ("bundle", "success"),
                               ("android_test", "success"), ("gradle", "success"), ("apk_upload", "success")):
            if outcomes.get(step) != expected:
                raise ValueError(f"{mode}: expected {step}={expected}, got {outcomes.get(step)!r}")
    return mode


if __name__ == "__main__":
    selection = enforce(json.loads(os.environ["CHECK_RESULTS"]))
    print(f"Required checks passed for {selection}")
