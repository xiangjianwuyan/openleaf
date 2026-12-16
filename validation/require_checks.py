#!/usr/bin/env python3
"""Validate the actual Actions job results, including intentional skips."""

import json
import os


def enforce(needs):
    classification = needs["classify"]
    if classification["result"] != "success":
        raise ValueError("Classification or its self-tests did not succeed")
    mode = classification["outputs"].get("mode")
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

    if core and needs["core"]["outputs"].get("tests") != "success":
        raise ValueError("The selected core runner did not succeed")
    if android:
        outcomes = needs["app"]["outputs"]
        for step, expected in (("rn", "success" if rn else "skipped"), ("gradle", "success")):
            if outcomes.get(step) != expected:
                raise ValueError(f"{mode}: expected {step}={expected}, got {outcomes.get(step)!r}")
    return mode


if __name__ == "__main__":
    selection = enforce(json.loads(os.environ["CHECK_RESULTS"]))
    print(f"Required checks passed for {selection}")
