#!/usr/bin/env python3
"""文件名：visualize_workflow.py
模块：OpenLeaf 验证台账。职责：分别展示历史记录与可确定的最近一轮产品验证。
"""

from __future__ import annotations

import argparse
import datetime as dt
import html
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Any

STATUSES = ("PASS", "FAIL", "BLOCKED", "NOT RUN")
COLORS = {
    "PASS": "#15803d",
    "FAIL": "#b91c1c",
    "BLOCKED": "#b45309",
    "NOT RUN": "#64748b",
}
PIPELINE = (
    ("Intake", "目标、范围和输入"),
    ("Core", "纯逻辑与回归"),
    ("RN", "测试、类型和 bundle"),
    ("Android", "构建、单测和 Lint"),
    ("Device", "真实设备验收"),
    ("Evidence", "证据归档与交付"),
)


def is_under_build(path: Path) -> bool:
    """Keep recursive discovery focused on evidence/, never sweep generated build output."""
    return "build" in {part.lower() for part in path.parts}


def source_files(
    args: argparse.Namespace,
) -> tuple[list[Path], list[dict[str, str]]]:
    files: set[Path] = set()
    errors: list[dict[str, str]] = []
    if args.evidence_dir.exists():
        files.update(
            path
            for path in args.evidence_dir.rglob("*.json")
            if path.is_file() and not is_under_build(path)
        )
    for path in args.input:
        if path.suffix.lower() != ".json":
            errors.append(
                {"path": path.as_posix(), "error": "显式输入必须是 .json 文件"}
            )
        elif not path.is_file():
            errors.append(
                {"path": path.as_posix(), "error": "指定输入文件不存在或不是普通文件"}
            )
        else:
            files.add(path)
    return sorted(files, key=lambda path: path.as_posix().lower()), errors


def load_documents(
    files: list[Path],
) -> tuple[list[dict[str, Any]], list[dict[str, str]]]:
    documents: list[dict[str, Any]] = []
    errors: list[dict[str, str]] = []
    for path in files:
        try:
            payload = json.loads(path.read_text(encoding="utf-8-sig"))
            if not isinstance(payload, dict):
                raise ValueError("顶层 JSON 必须是对象")
            documents.append({"path": path.as_posix(), "data": payload})
        except (OSError, UnicodeError, json.JSONDecodeError, ValueError) as exc:
            errors.append({"path": path.as_posix(), "error": str(exc)})
    return documents, errors


def normalize_status(check: Any) -> tuple[str, str]:
    if not isinstance(check, dict):
        return "NOT RUN", ""
    raw = str(check.get("status", "NOT RUN")).strip().upper()
    return (raw, "") if raw in STATUSES else ("NOT RUN", raw)


def check_rows(document: dict[str, Any]) -> list[dict[str, Any]]:
    checks = document["data"].get("checks", [])
    if not isinstance(checks, list):
        return []
    rows = []
    for index, raw_check in enumerate(checks, 1):
        check = raw_check if isinstance(raw_check, dict) else {}
        status, unknown_status = normalize_status(check)
        note = str(check.get("note", check.get("blockedReason", "")) or "")
        if unknown_status:
            note = f"未知状态“{unknown_status}”，按 NOT RUN 显示。 {note}".strip()
        evidence = check.get("evidence", [])
        rows.append(
            {
                "id": str(check.get("id", index)),
                "name": str(check.get("name", "未命名检查")),
                "status": status,
                "unknownStatus": unknown_status,
                "passed": check.get("passed"),
                "failed": check.get("failed"),
                "evidence": evidence if isinstance(evidence, list) else [],
                "note": note,
            }
        )
    return rows


def document_summary(document: dict[str, Any]) -> dict[str, Any]:
    """按原记录统计，旧日报通过专用文件名识别，不能充当产品测试证据。"""
    rows = check_rows(document)
    counts = Counter(row["status"] for row in rows)
    data = document["data"]
    workspace = data.get("workspace")
    workspace = workspace if isinstance(workspace, dict) else {}
    change = data.get("change")
    change = change if isinstance(change, dict) else {}
    kind = data.get("evidenceType") or (
        "daily-review" if Path(document["path"]).name.startswith("daily-review-") else "verification"
    )
    return {
        "source": document["path"],
        "evidenceType": kind,
        "date": str(data.get("date", "")),
        "commitOrSnapshotId": str(workspace.get("commitOrSnapshotId") or ""),
        "snapshotAt": str(workspace.get("snapshotAt", "")),
        "checkedAt": str(workspace.get("checkedAt", "")),
        "goal": str(change.get("goal", "")),
        "counts": {status: counts.get(status, 0) for status in STATUSES},
        "totalChecks": len(rows),
    }


def document_sort_key(document: dict[str, Any]) -> tuple[str, str, str]:
    """兼容 S2 交接中的旧排序复现命令。文件名只用于复现，不能判定最新验证。"""
    item = document_summary(document)
    return item["date"], item["checkedAt"], item["source"]


def check_time(item: dict[str, Any]) -> tuple[str, str]:
    """先将带时区的检查时刻换算为项目时间。缺少时区时只信任记录的日期。"""
    try:
        instant = dt.datetime.fromisoformat(item["checkedAt"].replace("Z", "+00:00"))
        if instant.tzinfo is not None:
            local = instant.astimezone(dt.timezone(dt.timedelta(hours=8)))
            return local.date().isoformat(), local.isoformat(timespec="microseconds")
    except (ValueError, OverflowError):
        pass
    try:
        return dt.date.fromisoformat(item["date"]).isoformat(), ""
    except ValueError:
        return "", ""


def select_latest(summaries: list[dict[str, Any]]) -> tuple[dict | None, str, list[str]]:
    """只在日期或实际检查时刻能唯一确定最近验证时给出结果，绝不用文件名裁决。"""
    items = [s for s in summaries if s["evidenceType"] == "verification"]
    if not items:
        return None, "没有可用的产品验证记录", []
    day = max(check_time(s)[0] for s in items)
    candidates = [s for s in items if check_time(s)[0] in ("", day)]
    untimed = [s for s in candidates if not check_time(s)[1]]
    if untimed and (len(candidates) > 1 or any(s["checkedAt"] for s in untimed)):
        return None, "无法确定最新：候选记录的检查时间缺失或无效", [s["source"] for s in candidates]
    newest = max(check_time(s) for s in candidates)
    winners = [s for s in candidates if check_time(s) == newest]
    if len(winners) != 1:
        return None, "无法确定最新：多份验证的检查时刻相同", [s["source"] for s in winners]
    return winners[0], "", []


def pipeline_svg() -> str:
    width, height = 1160, 220
    box_width, box_height, gap, left, top = 166, 94, 24, 30, 58
    pieces = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" role="img" aria-label="OpenLeaf 验证工作流">',
        '<defs><marker id="arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto"><path d="M0,0 L8,4 L0,8 z" fill="#94a3b8"/></marker></defs>',
        '<rect width="100%" height="100%" fill="#f8fafc" rx="18"/>',
        '<text x="30" y="30" font-family="Segoe UI, sans-serif" font-size="14" fill="#475569">证据驱动的交付路径</text>',
    ]
    for index, (title, subtitle) in enumerate(PIPELINE):
        x = left + index * (box_width + gap)
        if index < len(PIPELINE) - 1:
            pieces.append(
                f'<line x1="{x + box_width}" y1="{top + box_height / 2}" '
                f'x2="{x + box_width + gap - 6}" y2="{top + box_height / 2}" '
                'stroke="#94a3b8" stroke-width="3" marker-end="url(#arrow)"/>'
            )
        pieces.append(
            f'<rect x="{x}" y="{top}" width="{box_width}" height="{box_height}" '
            'rx="14" fill="#ffffff" stroke="#cbd5e1" stroke-width="2"/>'
        )
        pieces.append(
            f'<text x="{x + 14}" y="{top + 31}" font-family="Segoe UI, sans-serif" '
            f'font-size="20" font-weight="700" fill="#0f172a">{html.escape(title)}</text>'
        )
        pieces.append(
            f'<text x="{x + 14}" y="{top + 58}" font-family="Segoe UI, sans-serif" '
            f'font-size="13" fill="#475569">{html.escape(subtitle)}</text>'
        )
    pieces.append("</svg>")
    return "".join(pieces)


def status_bars_svg(counts: dict[str, int]) -> str:
    max_count = max(max(counts.values(), default=0), 1)
    pieces = [
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 720 270" role="img" aria-label="最新证据状态统计">',
        '<rect width="100%" height="100%" fill="#ffffff" rx="16"/>',
    ]
    for index, status in enumerate(STATUSES):
        y = 38 + index * 52
        value = counts.get(status, 0)
        bar_width = round(480 * value / max_count)
        pieces.extend(
            [
                f'<text x="24" y="{y + 18}" font-family="Segoe UI, sans-serif" '
                f'font-size="15" fill="#334155">{html.escape(status)}</text>',
                f'<rect x="130" y="{y + 3}" width="480" height="24" rx="12" fill="#e2e8f0"/>',
                f'<rect x="130" y="{y + 3}" width="{bar_width}" height="24" '
                f'rx="12" fill="{COLORS[status]}"/>',
                f'<text x="630" y="{y + 20}" font-family="Segoe UI, sans-serif" '
                f'font-size="16" font-weight="700" fill="{COLORS[status]}">{value}</text>',
            ]
        )
    pieces.append("</svg>")
    return "".join(pieces)


def escape(value: Any) -> str:
    return html.escape(str(value if value is not None else ""), quote=True)


def render_html(
    title: str,
    payload: dict[str, Any],
    latest_rows: list[dict[str, Any]],
) -> str:
    latest = payload.get("latest") or {}
    latest_counts = latest.get("counts", {status: 0 for status in STATUSES})
    cards = "".join(
        f'<div class="card"><div class="label">{escape(status)}</div>'
        f'<div class="value" style="color:{COLORS[status]}">{latest_counts[status]}</div>'
        '<div class="hint">最新证据</div></div>'
        for status in STATUSES
    )
    check_rows_html = "".join(
        "<tr>"
        f'<td>{escape(row["id"])}</td><td>{escape(row["name"])}</td>'
        f'<td><span class="pill" style="background:{COLORS[row["status"]]}">'
        f'{escape(row["status"])}</span></td>'
        f'<td>{escape(row["passed"])}</td><td>{escape(row["failed"])}</td>'
        f'<td>{escape(row["note"])}</td></tr>'
        for row in latest_rows
    ) or '<tr><td colspan="6" class="muted">最新证据没有检查项</td></tr>'
    kinds = {"daily-review": "日常复盘", "verification": "产品验证"}
    history_rows = "".join(
        "<tr>"
        f'<td>{escape(item["source"])}</td>'
        f'<td>{escape(kinds.get(str(item["evidenceType"]), item["evidenceType"]))}</td>'
        f'<td>{escape(item["checkedAt"] or item["date"])}</td>'
        f'<td>{escape(item["commitOrSnapshotId"] or "未记录")}</td>'
        f'<td>{item["totalChecks"]}</td>'
        + "".join(f'<td>{item["counts"][status]}</td>' for status in STATUSES)
        + "</tr>"
        for item in payload["documents"]
    ) or '<tr><td colspan="9" class="muted">没有有效证据文件</td></tr>'
    errors = "".join(
        f'<li>{escape(error["path"])}：{escape(error["error"])}</li>'
        for error in payload["errors"]
    )
    error_block = (
        f'<div class="warning"><strong>证据读取错误</strong><ul>{errors}</ul></div>'
        if errors
        else ""
    )
    style = """
    :root{color-scheme:light;--ink:#0f172a;--muted:#64748b;--line:#e2e8f0;--bg:#f1f5f9}
    *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font-family:"Segoe UI","Microsoft YaHei",sans-serif;line-height:1.5}
    main{max-width:1240px;margin:0 auto;padding:32px 22px 52px}h1{margin:0 0 6px;font-size:30px}h2{font-size:20px;margin:0 0 16px}
    p{margin:0 0 12px}.muted,.meta{color:var(--muted)}.meta{font-size:13px;margin-bottom:24px}
    .cards{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px}.card{border:1px solid var(--line);border-radius:14px;padding:16px;background:#fff}
    .label{font-size:13px;color:var(--muted)}.value{font-size:34px;font-weight:750;line-height:1.15;margin:5px 0}.hint{font-size:12px;color:var(--muted)}
    .panel{background:#fff;border:1px solid var(--line);border-radius:16px;padding:22px;margin:18px 0;box-shadow:0 2px 10px #0f172a0a}
    .chart{overflow:auto}.chart svg{display:block;width:100%;min-width:500px;height:auto}table{width:100%;border-collapse:collapse;font-size:13px}
    th,td{padding:10px 9px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}th{color:#475569;font-weight:650;background:#f8fafc}
    .pill{display:inline-block;color:#fff;border-radius:999px;padding:2px 9px;font-size:12px;font-weight:700;white-space:nowrap}
    .warning{border:1px solid #fbbf24;background:#fffbeb;color:#78350f;border-radius:12px;padding:14px 18px;margin:18px 0}
    .warning ul{margin:6px 0 0 20px;padding:0}code{font-family:Consolas,monospace;font-size:.92em}
    @media(max-width:800px){.cards{grid-template-columns:repeat(2,minmax(0,1fr))}main{padding:22px 12px}}
    """
    # 缺少可靠顺序时不显示零计数卡片，避免把“不确定”误读成没有失败。
    latest_block = f"""<div class="cards">{cards}</div>
<section class="panel"><h2>最新产品验证</h2><div class="chart">{status_bars_svg(latest_counts)}</div>
<p><strong>{escape(latest.get("source", "无"))}</strong>　·　{escape(latest.get("goal", ""))}</p>
<p>检查项：{latest.get("totalChecks", 0)}　·　检查时间：{escape(latest.get("checkedAt") or "未记录")}</p>
<p>快照：{escape(latest.get("commitOrSnapshotId") or "未记录")}　·　采集时间：{escape(latest.get("snapshotAt") or "未记录")}</p></section>
<section class="panel"><h2>最新检查项</h2><div style="overflow:auto"><table>
<thead><tr><th>ID</th><th>检查</th><th>状态</th><th>通过</th><th>失败</th><th>备注</th></tr></thead>
<tbody>{check_rows_html}</tbody></table></div></section>"""
    if payload["latestReason"]:
        candidates = "".join(f"<li>{escape(path)}</li>" for path in payload["latestCandidates"])
        latest_block = f'<div class="warning"><strong>{escape(payload["latestReason"])}</strong><ul>{candidates}</ul></div>'
    return f"""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>{escape(title)}</title><style>{style}</style></head><body><main>
<h1>{escape(title)}</h1>
<div class="meta">生成时间：{escape(payload["generatedAt"])}</div>
{error_block}{latest_block}
<section class="panel"><h2>工作流</h2>{pipeline_svg()}</section>
<section class="panel"><h2>历史证据（逐份显示，不跨轮次累计）</h2><div style="overflow:auto"><table>
<thead><tr><th>来源</th><th>类型</th><th>检查时间或日期</th><th>提交或快照</th><th>检查数</th><th>PASS</th><th>FAIL</th><th>BLOCKED</th><th>NOT RUN</th></tr></thead>
<tbody>{history_rows}</tbody></table></div></section>
<p class="meta">机器可读汇总：<code>workflow-summary.json</code>。PASS / FAIL 忠实显示证据中的单项记录；若台账保留修复前失败和复测结果，它们会分别呈现。本页不裁定最终门禁结论，也不代表未执行的设备或发布验收已通过。</p>
</main></body></html>"""


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--evidence-dir",
        type=Path,
        default=Path("validation/evidence"),
        help="递归读取 JSON 证据的目录（默认 validation/evidence）",
    )
    parser.add_argument(
        "--input",
        action="append",
        type=Path,
        default=[],
        help="额外的 .json 证据文件，可重复指定",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path("build/visualization"),
        help="生成物目录（默认 build/visualization）",
    )
    parser.add_argument("--title", default="OpenLeaf 项目可视化")
    args = parser.parse_args(argv)

    files, input_errors = source_files(args)
    if not files and not input_errors:
        print(f"未找到 JSON 证据：{args.evidence_dir}", file=sys.stderr)
        return 2

    documents, errors = load_documents(files)
    errors = input_errors + errors
    summaries = sorted(map(document_summary, documents), key=check_time)
    latest, reason, candidates = select_latest(summaries)
    latest_document = next((d for d in documents if latest and d["path"] == latest["source"]), None)
    latest_rows = check_rows(latest_document) if latest_document else []
    payload = {
        "schemaVersion": 1,
        "generatedAt": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat(),
        "inputs": [path.as_posix() for path in files],
        "errors": errors,
        "documents": summaries,
        "latest": latest,
        "latestReason": reason,
        "latestCandidates": candidates,
        "latestChecks": latest_rows,
        "pipeline": [
            {"stage": stage, "description": description}
            for stage, description in PIPELINE
        ],
    }

    output = args.output_dir
    output.mkdir(parents=True, exist_ok=True)
    (output / "workflow-summary.json").write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    (output / "workflow-dashboard.html").write_text(
        render_html(args.title, payload, latest_rows), encoding="utf-8"
    )
    print(f"生成 {output / 'workflow-dashboard.html'}")
    if reason:
        print(f"证据文件={len(documents)} {reason}")
    else:
        print(f"证据文件={len(documents)} 检查项={latest['totalChecks']} "
              + " ".join(f'{status}={latest["counts"][status]}' for status in STATUSES))
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
