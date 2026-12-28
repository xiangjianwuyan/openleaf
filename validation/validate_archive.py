"""文件名：validate_archive.py。模块：CI。职责：校验纯归档变更及仓库本地引用。"""

import datetime
import json
from pathlib import Path
import re
import sys
from urllib.parse import unquote, urlsplit

from classify_change_types import is_archive, is_evidence


def local_path(root, parent, name, *, require_file=False):
    """任何本地引用均不得越出检出根；build/ 原始日志不随仓库发布。"""
    if not name or "\\" in name or Path(name).is_absolute() or re.match(r"^\w:", name):
        raise ValueError(f"Invalid local path: {name}")
    target = (parent / name).resolve()
    if not target.is_relative_to(root):
        raise ValueError(f"Reference escapes the checkout: {name}")
    # 离线日志允许缺失；设备证据不能用目录代替文件，普通说明链接仍可指向目录。
    if require_file and (name.split("/")[-1] in {"", ".", ".."} or target == root / "build"
                         or (target.exists() and not target.is_file())):
        raise ValueError(f"Expected an evidence file: {name}")
    if not target.is_relative_to(root / "build") and not target.exists():
        raise ValueError(f"Missing local reference: {name}")


def unique_object(pairs):
    """逐层检查原始键值对，防止后写的状态或摘要无声覆盖原始记录。"""
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"Duplicate JSON key: {key}")
        obj[key] = value
    return obj


def reject_constant(value):
    """Python 默认接受 NaN 和正负 Infinity，但它们不是合法 JSON 常量。"""
    raise ValueError(f"Invalid JSON constant: {value}")


def check_json(root, text):
    """兼容旧台账的可选字段；未知结果不能被静默归一为未执行。"""
    doc = json.loads(text, object_pairs_hook=unique_object, parse_constant=reject_constant)
    # Python 中 true、1.0 与 1 相等；台账版本必须是 JSON 整数。
    if not isinstance(doc, dict) or type(doc.get("schemaVersion")) is not int or doc["schemaVersion"] != 1:
        raise ValueError("Expected evidence schemaVersion 1")
    datetime.date.fromisoformat(doc["date"])
    if not all(isinstance(doc.get(key), dict) for key in ("workspace", "change", "release")):
        raise ValueError("Missing workspace, change or release")
    if not isinstance(doc["change"].get("goal"), str) or not doc["change"]["goal"].strip():
        raise ValueError("Missing evidence goal")
    # 兼容没有候选字段的旧台账和没有设备验收的治理变更；非空路径沿用证据引用规则。
    candidate = doc.get("candidate", {})
    if not isinstance(candidate, dict):
        raise ValueError("Invalid evidence candidate")
    device_ref = candidate.get("samePackageDeviceEvidence", "")
    if not isinstance(device_ref, str):
        raise ValueError("Expected device evidence path")
    if device_ref:
        local_path(root, root, device_ref, require_file=True)
    checks = doc.get("checks")
    if not isinstance(checks, list) or not checks:
        raise ValueError("Missing evidence checks")
    seen = set()
    for item in checks:
        if not isinstance(item, dict) or any(not isinstance(item.get(k), str) or not item[k].strip()
                                             for k in ("id", "name", "status")):
            raise ValueError("Invalid evidence check")
        if item["id"] in seen or item["status"] not in {"PASS", "FAIL", "BLOCKED", "NOT RUN"}:
            raise ValueError("Duplicate check or unknown status")
        seen.add(item["id"])
        refs = item.get("evidence", [])
        if not isinstance(refs, list) or not all(isinstance(ref, str) for ref in refs):
            raise ValueError("Evidence references must be a list of paths")
        for ref in refs:
            local_path(root, root, ref)


def markdown_prose(text):
    """忽略围栏代码块；只有同类且不短于起始围栏的标记才能结束示例。"""
    closing = None
    for line in text.splitlines():
        if closing is not None:
            if closing.fullmatch(line):
                closing = None
            continue
        opening = re.fullmatch(r" {0,3}(`{3,})[^`]*| {0,3}(~{3,}).*", line)
        if opening:
            fence = opening[1] or opening[2]
            closing = re.compile(r" {0,3}" + re.escape(fence) + fence[0] + r"*[ \t]*")
            continue
        yield re.sub(r"`[^`]*`", "", line)


def check_archive(root, paths):
    """按分类器留下的实际路径检查文件；不把新增的链接文件当作文档读取。"""
    root = root.resolve()
    for path in paths:
        source = root / path
        if not is_archive(path) or source.resolve() != source or not source.is_file():
            raise ValueError(f"Invalid archive file: {path}")
        try:
            text = source.read_text(encoding="utf-8-sig")
            if not text.strip() or "\0" in text:
                raise ValueError("Empty or binary archive")
            if is_evidence(path):
                check_json(root, text)
                continue
            # 排除代码块和行内样例；检查行内链接、图片与引用式定义的文件部分。
            prose = "\n".join(markdown_prose(text))
            for link in re.finditer(r'(?m)(?:\]\(\s*|^\s{0,3}\[[^]\n]+\]:\s*)(<[^>\n]+>|[^\s)]+)', prose):
                url = urlsplit(link[1].strip("<>"))
                if url.scheme in {"http", "https", "mailto"} or not url.path and not url.netloc:
                    continue
                if url.scheme or url.netloc:
                    raise ValueError("Unsupported link target")
                local_path(root, source.parent, unquote(url.path))
        except (ValueError, KeyError, TypeError) as exc:
            raise ValueError(f"{path}: {exc}") from exc


if __name__ == "__main__":
    selection = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    if selection.get("archive"):
        check_archive(Path(__file__).resolve().parents[1], selection["paths"])
        print(f"Archive OK: {len(selection['paths'])} files")
    else:
        print("Archive validation skipped: the selected change is not a pure archive change.")
