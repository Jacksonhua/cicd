#!/usr/bin/env python3
"""生成进度视图：docs/PROGRESS.md 与 docs/progress.html

单一数据源：docs/progress.json
对应 Windows 版 scripts/build-progress.ps1，两者输出一致，按环境分别维护。
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATA = json.loads((ROOT / "docs" / "progress.json").read_text(encoding="utf-8"))

STATUS_TEXT = {"done": "已完成", "next": "进行中", "wip": "进行中", "planned": "未开始"}
STATUS_CLASS = {"done": "done", "next": "next", "wip": "wip", "planned": "planned"}


def counts(milestone: dict) -> tuple[int, int]:
    tasks = milestone.get("tasks") or []
    if tasks:
        done = sum(1 for t in tasks if t.get("status") == "done")
        return len(tasks), done
    count = int(milestone.get("taskCount", 0))
    return count, (count if milestone.get("status") == "done" else 0)


total = 0
finished = 0
for m in DATA["milestones"]:
    c, d = counts(m)
    total += c
    finished += d
pct = round(100 * finished / total) if total else 0

# ---------------- Markdown ----------------
md: list[str] = []
md.append("# 项目进度")
md.append("")
md.append("> 本文件由 `docs/progress.json` 生成，请勿手改。"
          "更新进度：编辑 JSON → 运行 `scripts/build-progress.ps1`（Windows）"
          "或 `python3 scripts/build-progress.py`（Linux/macOS）。")
md.append("")
md.append(f"最后更新：**{DATA['updated']}** · 当前里程碑：**{DATA['currentMilestone']}** "
          f"· 总进度：**{finished} / {total}（{pct}%）**")
md.append("")
md.append("| 里程碑 | 状态 | 任务 | 测试 | 内容 |")
md.append("|---|---|---|---|---|")
for m in DATA["milestones"]:
    c, d = counts(m)
    tests = str(m["tests"]) if "tests" in m else "—"
    md.append(f"| {m['id']} {m['name']} | {STATUS_TEXT[m['status']]} | {d} / {c} | {tests} | {m['summary']} |")
md.append("")

for m in DATA["milestones"]:
    tasks = m.get("tasks") or []
    if not tasks:
        continue
    md.append(f"## {m['id']} {m['name']} 任务明细")
    md.append("")
    md.append("| # | 任务 | 状态 | 提交 | 备注 |")
    md.append("|---|---|---|---|---|")
    for t in tasks:
        commits = " ".join(t.get("commits") or [])
        md.append(f"| {t['id']} | {t['name']} | {STATUS_TEXT[t['status']]} | `{commits}` | {t['note']} |")
    md.append("")

md.append("## 如何验证")
md.append("")
md.append("Windows：")
md.append("")
md.append("```powershell")
md.append("cd backend; .\\mvnw.cmd test          # H2 内存库")
md.append("powershell -ExecutionPolicy Bypass -File demo\\m1-demo.ps1   # 端到端 demo")
md.append("```")
md.append("")
md.append("Linux / macOS：")
md.append("")
md.append("```bash")
md.append("cd backend && ./mvnw -B test          # H2 内存库")
md.append("./demo/m1-demo.sh                     # 端到端 demo")
md.append("```")
md.append("")
md.append("生产路径（MySQL）见 `docs/demo/m1-walkthrough.md`。")

(ROOT / "docs" / "PROGRESS.md").write_text("\n".join(md) + "\n", encoding="utf-8", newline="\n")

# ---------------- HTML ----------------
rows: list[str] = []
for m in DATA["milestones"]:
    c, d = counts(m)
    tests = str(m["tests"]) if "tests" in m else "—"
    cls = STATUS_CLASS[m["status"]]
    rows.append(f'      <article class="ms {cls}">')
    rows.append(f'        <header><span class="id">{m["id"]}</span><b>{m["name"]}</b>'
                f'<span class="chip {cls}">{STATUS_TEXT[m["status"]]}</span></header>')
    rows.append(f'        <p>{m["summary"]}</p>')
    rows.append(f'        <footer><span>任务 <b>{d} / {c}</b></span><span>测试 <b>{tests}</b></span></footer>')
    rows.append('      </article>')

sections: list[str] = []
for m in DATA["milestones"]:
    tasks = m.get("tasks") or []
    if not tasks:
        continue
    sections.append(f'  <h2>{m["id"]} {m["name"]} 任务明细</h2>')
    sections.append('  <table>')
    sections.append('    <thead><tr><th>#</th><th>任务</th><th>状态</th><th>提交</th><th>备注</th></tr></thead>')
    sections.append('    <tbody>')
    for t in tasks:
        commits = " ".join(t.get("commits") or [])
        sections.append('      <tr>')
        sections.append(f'        <td class="num">{t["id"]}</td>')
        sections.append(f'        <td class="name">{t["name"]}</td>')
        sections.append(f'        <td>{STATUS_TEXT[t["status"]]}</td>')
        sections.append(f'        <td class="mono">{commits}</td>')
        sections.append(f'        <td class="note">{t["note"]}</td>')
        sections.append('      </tr>')
    sections.append('    </tbody>')
    sections.append('  </table>')

HTML = """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<title>CI/CD 项目进度</title>
<style>
  :root{
    --paper:#F2EFE6;--paper-2:#E8E3D6;--ink:#15150F;--ink-2:#3D3B31;--ink-3:#6B6659;
    --rule:#CFC6B4;--rule-2:#DCD5C4;--signal:#C2410C;--ok:#2C6350;--idle:#7A7466;
    --sans:Bahnschrift,"Microsoft YaHei UI","Microsoft YaHei",sans-serif;
    --display:"Bahnschrift SemiCondensed",Bahnschrift,"Microsoft YaHei UI",sans-serif;
    --mono:"Cascadia Code",Consolas,"Courier New",monospace;
  }
  *{box-sizing:border-box;margin:0;padding:0}
  body{background:var(--paper);color:var(--ink);font-family:var(--sans);
    background-image:repeating-linear-gradient(0deg,rgba(21,21,15,.03) 0 1px,transparent 1px 28px),
      repeating-linear-gradient(90deg,rgba(21,21,15,.03) 0 1px,transparent 1px 28px);
    padding:36px 40px 60px;max-width:1180px;margin:0 auto}
  .top{display:flex;align-items:flex-end;justify-content:space-between;border-bottom:1px solid var(--ink);padding-bottom:18px}
  h1{font-family:var(--display);font-size:44px;letter-spacing:-.02em;line-height:1}
  h1 small{display:block;font-family:var(--mono);font-size:10px;letter-spacing:.2em;color:var(--ink-3);margin-top:8px;font-weight:400}
  .meta{font-family:var(--mono);font-size:10.5px;color:var(--ink-3);text-align:right;line-height:1.8}
  .meta b{color:var(--ink)}
  .overall{margin:26px 0 30px}
  .overall .line{display:flex;justify-content:space-between;font-family:var(--mono);font-size:10px;color:var(--ink-3);letter-spacing:.1em;margin-bottom:8px}
  .bar{height:10px;background:var(--paper-2);border:1px solid var(--ink)}
  .bar i{display:block;height:100%;background:var(--signal)}
  .msgrid{display:grid;grid-template-columns:repeat(auto-fit,minmax(250px,1fr));gap:14px;margin-bottom:34px}
  .ms{border:1px solid var(--ink);padding:14px 16px;position:relative;background:rgba(255,255,255,.35)}
  .ms::before{content:"";position:absolute;left:0;top:0;bottom:0;width:3px;background:var(--idle)}
  .ms.done::before{background:var(--ok)}
  .ms.next::before{background:var(--signal)}
  .ms header{display:flex;align-items:baseline;gap:9px;margin-bottom:8px}
  .ms .id{font-family:var(--mono);font-size:9px;color:var(--ink-3)}
  .ms b{font-size:15px}
  .chip{margin-left:auto;font-family:var(--mono);font-size:8.5px;letter-spacing:.08em;
    border:1px solid var(--rule);padding:2px 6px;color:var(--ink-2)}
  .chip.done{border-color:var(--ok);color:var(--ok)}
  .chip.next{border-color:var(--signal);color:var(--signal)}
  .ms p{font-size:12px;color:var(--ink-2);line-height:1.6;min-height:38px}
  .ms footer{display:flex;gap:16px;margin-top:10px;padding-top:8px;border-top:1px solid var(--rule-2);
    font-family:var(--mono);font-size:9.5px;color:var(--ink-3)}
  .ms footer b{color:var(--ink)}
  h2{font-family:var(--display);font-size:24px;margin:0 0 12px}
  table{width:100%;border-collapse:collapse}
  th{text-align:left;font-family:var(--mono);font-size:8.5px;letter-spacing:.12em;color:var(--ink-3);
    text-transform:uppercase;font-weight:500;padding:0 10px 7px 0;border-bottom:1px solid var(--ink)}
  td{padding:8px 10px 8px 0;border-bottom:1px solid var(--rule-2);font-size:12px;vertical-align:top}
  td.num{font-family:var(--mono);color:var(--ink-3);width:32px}
  td.name{font-weight:600}
  td.mono{font-family:var(--mono);font-size:10px;color:var(--ink-3);white-space:nowrap}
  td.note{color:var(--ink-2);font-size:11.5px}
  .dot{display:inline-block;width:6px;height:6px;border-radius:50%;background:var(--ok);margin-right:6px}
  .foot{margin-top:26px;font-family:var(--mono);font-size:9.5px;color:var(--ink-3);line-height:1.9}
  code{font-family:var(--mono);font-size:10.5px;background:var(--paper-2);padding:1px 4px}
</style>
</head>
<body>
  <div class="top">
    <h1>CI/CD 项目进度<small>SELF-HOSTED PIPELINE · MILESTONE BOARD</small></h1>
    <div class="meta">
      最后更新 <b>@@UPDATED@@</b><br>
      当前里程碑 <b>@@CURRENT@@</b><br>
      完成度 <b>@@DONE@@ / @@TOTAL@@</b>
    </div>
  </div>

  <div class="overall">
    <div class="line"><span>OVERALL</span><span>@@PCT@@%</span></div>
    <div class="bar"><i style="width:@@PCT@@%"></i></div>
  </div>

  <div class="msgrid">
@@ROWS@@  </div>

@@SECTIONS@@
  <div class="foot">
    本页由 <code>docs/progress.json</code> 生成：编辑 JSON 后运行 <code>scripts/build-progress.ps1</code>（Windows）或 <code>python3 scripts/build-progress.py</code>（Linux/macOS），会同时更新 <code>docs/PROGRESS.md</code> 与本页。<br>
    验证 Windows：<code>cd backend; .\\mvnw.cmd test</code> · <code>demo\\m1-demo.ps1</code><br>
    验证 Linux：<code>cd backend &amp;&amp; ./mvnw -B test</code> · <code>./demo/m1-demo.sh</code><br>
    生产路径：<code>docs/demo/m1-walkthrough.md</code>
  </div>
</body>
</html>
"""

html = (
    HTML.replace("@@UPDATED@@", DATA["updated"])
    .replace("@@CURRENT@@", DATA["currentMilestone"])
    .replace("@@DONE@@", str(finished))
    .replace("@@TOTAL@@", str(total))
    .replace("@@PCT@@", str(pct))
    .replace("@@ROWS@@", "\n".join(rows) + "\n")
    .replace("@@SECTIONS@@", "\n".join(sections) + "\n\n")
)

(ROOT / "docs" / "progress.html").write_text(html.rstrip("\n"), encoding="utf-8", newline="\n")

print("generated:")
print(f"  {ROOT / 'docs' / 'PROGRESS.md'}")
print(f"  {ROOT / 'docs' / 'progress.html'}")
print(f"progress: {finished} / {total} ({pct}%)")
