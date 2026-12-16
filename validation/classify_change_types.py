#!/usr/bin/env python3
"""Select OpenLeaf CI checks from changed paths, failing closed to the full suite."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys


CORE_SOURCE_PREFIX = "app/src/main/java/org/openleaf/reader/core/"
CORE_HELPERS = {
    "app/src/main/java/org/openleaf/reader/LocalTextDocument.java",
    "app/src/main/java/org/openleaf/reader/ExtensionPackTextReport.java",
    "app/src/main/java/org/openleaf/reader/ReaderPaging.java",
    "app/src/main/java/org/openleaf/reader/ExtensionPackBoundary.java",
    "app/src/main/java/org/openleaf/reader/EpubPageLayout.java",
}
ANDROID_ONLY = (
    "app/src/main/res/", "app/src/main/jniLibs/", "app/src/main/cpp/",
    "app/src/debug/res/", "app/src/test/", "app/src/androidTest/",
)


def full_selection(reason, paths=None):
    return {
        "mode": "full",
        "core": True,
        "rn": True,
        "android": True,
        "full": True,
        "reason": reason,
        "paths": list(paths or []),
    }


def is_documentation(path):
    if path.startswith("docs/") and path.lower().endswith(".md"):
        return True
    return "/" not in path and path.lower().endswith(".md")


def classify_paths(paths):
    if not isinstance(paths, list) or not paths:
        return full_selection("No changed paths were available; run the full suite.")
    # Git always returns repository-relative paths with forward slashes.
    if any(not isinstance(p, str) or "\\" in p or any(part in {"", ".", ".."}
           for part in p.split("/")) for p in paths):
        return full_selection("Invalid path list; run the full suite.")
    normalized = sorted(set(paths))

    core = False
    rn = False
    android = False
    for path in normalized:
        if is_documentation(path):
            continue
        if path.endswith((".gradle", ".gradle.kts", ".cmake")) or path.split("/")[-1] in {
            "CMakeLists.txt", "package.json", "package-lock.json", "npm-shrinkwrap.json", "gradle.properties",
        }:
            return full_selection("Shared build configuration changed.", normalized)
        if path.startswith("core-tests/"):
            core = True
            continue
        if path.startswith(CORE_SOURCE_PREFIX) or path in CORE_HELPERS:
            core = True
            android = True
            continue
        if path.startswith(("rn-shell/", "app/src/main/cpp/rn/")) or path == "app/src/main/assets/index.android.bundle":
            rn = True
            android = True
            continue
        if path.startswith(ANDROID_ONLY):
            android = True
            continue
        # JVM and RN contract tests also read native sources and the manifest.
        return full_selection("Shared, cross-layer or unknown path changed.", normalized)

    if core and rn:
        return full_selection("Combined changes require all checks.", normalized)
    selected = [name for name, enabled in (("core", core), ("rn", rn), ("android", android)) if enabled]
    if not selected:
        return {
            "mode": "docs",
            "core": False,
            "rn": False,
            "android": False,
            "full": False,
            "reason": "Only recognized Markdown documentation changed.",
            "paths": normalized,
        }
    return {
        "mode": "+".join(selected),
        "core": core,
        "rn": rn,
        "android": android,
        "full": False,
        "reason": "Selected checks match the changed source paths.",
        "paths": normalized,
    }


def parse_name_status_z(payload):
    """Return both sides of additions, deletions, copies, and renames."""
    if payload and not payload.endswith(b"\0"):
        raise ValueError("Truncated Git diff")
    fields = payload.split(b"\0")
    paths = []
    index = 0
    while index < len(fields) - 1:
        status = fields[index].decode("ascii")
        if not re.fullmatch(r"[ADMT]|[RC]\d{1,3}", status):
            raise ValueError("Unknown Git diff status")
        index += 1
        count = 2 if status[:1] in {"R", "C"} else 1
        for _ in range(count):
            if index >= len(fields) or not fields[index]:
                raise ValueError("Malformed git diff --name-status -z output")
            paths.append(fields[index].decode("utf-8"))
            index += 1
    return paths


def collect_changed_paths(event, base, head, repo):
    if event not in {"pull_request", "push"}:
        return None, f"Event '{event}' has no trusted base/head pair; run the full suite."
    if any(not re.fullmatch(r"[0-9a-fA-F]{40}", sha or "") or sha == "0" * 40
           for sha in (base, head)):
        return None, "Missing, invalid or zero base/head SHA; run the full suite."

    separator = "..." if event == "pull_request" else ".."
    try:
        result = subprocess.run(
            ["git", "-C", str(repo), "diff", "--name-status", "-z", "--find-renames",
             f"{base}{separator}{head}", "--"],
            check=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        return parse_name_status_z(result.stdout), None
    except (OSError, subprocess.CalledProcessError, ValueError) as error:
        detail = error.stderr.decode("utf-8", "replace").strip() if isinstance(error, subprocess.CalledProcessError) else str(error)
        return None, f"Could not compare base/head ({detail}); run the full suite."


def write_outputs(selection, output_path):
    if not output_path:
        return
    with open(output_path, "a", encoding="utf-8", newline="\n") as stream:
        stream.write(f"mode={selection['mode']}\n")


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--event", default=os.environ.get("EVENT_NAME", ""))
    parser.add_argument("--base", default=os.environ.get("BASE_SHA", ""))
    parser.add_argument("--head", default=os.environ.get("HEAD_SHA", ""))
    parser.add_argument("--repo", type=Path, default=root)
    parser.add_argument("--shadow", action="store_true", help="Record the proposed mode but run everything")
    parser.add_argument("--paths-file", type=Path,
                        help="JSON array of paths for local classification checks; bypasses Git.")
    parser.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT"))
    parser.add_argument("--evidence", type=Path,
                        default=Path("build/change-gate/classification.json"))
    args = parser.parse_args()

    if args.paths_file:
        paths = json.loads(args.paths_file.read_text(encoding="utf-8"))
        selection = classify_paths(paths)
    else:
        paths, error = collect_changed_paths(args.event, args.base, args.head, args.repo)
        selection = full_selection(error) if error else classify_paths(paths)

    if args.shadow or os.environ.get("OPENLEAF_GATE_SHADOW", "").lower() == "true":
        proposed = selection
        selection = full_selection(f"Shadow run. Proposed mode: {proposed['mode']}.", proposed["paths"])
        selection["proposedMode"] = proposed["mode"]
        selection["proposedReason"] = proposed["reason"]
    selection.update(event=args.event, base=args.base, head=args.head)
    evidence_path = args.evidence if args.evidence.is_absolute() else root / args.evidence
    evidence_path.parent.mkdir(parents=True, exist_ok=True)
    evidence_path.write_text(json.dumps(selection, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    write_outputs(selection, args.github_output)

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8", newline="\n") as stream:
            stream.write(f"### Change gate: `{selection['mode']}`\n\n")
            stream.write(f"{selection['reason']}\n\n")
            stream.write(f"Changed paths: {len(selection['paths'])}. See the classification artifact.\n")

    print(f"CHANGE GATE mode={selection['mode']} core={selection['core']} "
          f"rn={selection['rn']} android={selection['android']}")
    print(selection["reason"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
