# 生成进度视图：docs/PROGRESS.md 与 docs/progress.html
# 单一数据源：docs/progress.json
# 注意：PowerShell 5.1 把反引号当转义符，源码里用 @@ 占位，输出时替换成反引号。
param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot)
)

$jsonPath = Join-Path $Root "docs\progress.json"
$data = [IO.File]::ReadAllText($jsonPath, [Text.Encoding]::UTF8) | ConvertFrom-Json
$tick = [string][char]96

$statusText = @{ done = "已完成"; next = "进行中"; wip = "进行中"; planned = "未开始" }
$statusClass = @{ done = "done"; next = "next"; wip = "wip"; planned = "planned" }

$totalTasks = 0
$doneTasks = 0
foreach ($m in $data.milestones) {
    if ($m.PSObject.Properties.Name -contains "tasks" -and $m.tasks) {
        $totalTasks += $m.tasks.Count
        $doneTasks += @($m.tasks | Where-Object { $_.status -eq "done" }).Count
    } elseif ($m.PSObject.Properties.Name -contains "taskCount") {
        $totalTasks += [int]$m.taskCount
        if ($m.status -eq "done") { $doneTasks += [int]$m.taskCount }
    }
}
$pct = if ($totalTasks -gt 0) { [math]::Round(100 * $doneTasks / $totalTasks) } else { 0 }

# ---------------- Markdown ----------------
$md = New-Object System.Text.StringBuilder
[void]$md.AppendLine("# 项目进度")
[void]$md.AppendLine("")
[void]$md.AppendLine("> 本文件由 @@docs/progress.json@@ 生成，请勿手改。更新进度：编辑 JSON → 运行 @@scripts/build-progress.ps1@@（Windows）或 @@python3 scripts/build-progress.py@@（Linux/macOS）。")
[void]$md.AppendLine("")
[void]$md.AppendLine("最后更新：**$($data.updated)** · 当前里程碑：**$($data.currentMilestone)** · 总进度：**$doneTasks / $totalTasks（$pct%）**")
[void]$md.AppendLine("")
[void]$md.AppendLine("| 里程碑 | 状态 | 任务 | 测试 | 内容 |")
[void]$md.AppendLine("|---|---|---|---|---|")
foreach ($m in $data.milestones) {
    if ($m.PSObject.Properties.Name -contains "tasks" -and $m.tasks) {
        $count = $m.tasks.Count
        $doneInM = @($m.tasks | Where-Object { $_.status -eq "done" }).Count
    } else {
        $count = if ($m.PSObject.Properties.Name -contains "taskCount") { $m.taskCount } else { 0 }
        $doneInM = if ($m.status -eq "done") { $count } else { 0 }
    }
    $tests = if ($m.PSObject.Properties.Name -contains "tests") { "$($m.tests)" } else { "—" }
    [void]$md.AppendLine("| $($m.id) $($m.name) | $($statusText[$m.status]) | $doneInM / $count | $tests | $($m.summary) |")
}
[void]$md.AppendLine("")

foreach ($m in $data.milestones) {
    if ($m.PSObject.Properties.Name -contains "tasks" -and $m.tasks) {
        [void]$md.AppendLine("## $($m.id) $($m.name) 任务明细")
        [void]$md.AppendLine("")
        [void]$md.AppendLine("| # | 任务 | 状态 | 提交 | 备注 |")
        [void]$md.AppendLine("|---|---|---|---|---|")
        foreach ($t in $m.tasks) {
            $commits = ($t.commits -join " ")
            [void]$md.AppendLine("| $($t.id) | $($t.name) | $($statusText[$t.status]) | @@$commits@@ | $($t.note) |")
        }
        [void]$md.AppendLine("")
    }
}

[void]$md.AppendLine("## 如何验证")
[void]$md.AppendLine("")
[void]$md.AppendLine("Windows：")
[void]$md.AppendLine("")
[void]$md.AppendLine("@@@@@@powershell")
[void]$md.AppendLine("cd backend; .\mvnw.cmd test          # H2 内存库")
[void]$md.AppendLine("powershell -ExecutionPolicy Bypass -File demo\m1-demo.ps1   # 端到端 demo")
[void]$md.AppendLine("@@@@@@")
[void]$md.AppendLine("")
[void]$md.AppendLine("Linux / macOS：")
[void]$md.AppendLine("")
[void]$md.AppendLine("@@@@@@bash")
[void]$md.AppendLine("cd backend && ./mvnw -B test          # H2 内存库")
[void]$md.AppendLine("./demo/m1-demo.sh                     # 端到端 demo")
[void]$md.AppendLine("@@@@@@")
[void]$md.AppendLine("")
[void]$md.AppendLine("生产路径（MySQL）见 @@docs/demo/m1-walkthrough.md@@。")

$mdPath = Join-Path $Root "docs\PROGRESS.md"
[IO.File]::WriteAllText($mdPath, $md.ToString().Replace("@@", $tick), (New-Object Text.UTF8Encoding($false)))

# ---------------- HTML ----------------
$rows = New-Object System.Text.StringBuilder
foreach ($m in $data.milestones) {
    if ($m.PSObject.Properties.Name -contains "tasks" -and $m.tasks) {
        $count = $m.tasks.Count
        $doneInM = @($m.tasks | Where-Object { $_.status -eq "done" }).Count
    } else {
        $count = if ($m.PSObject.Properties.Name -contains "taskCount") { $m.taskCount } else { 0 }
        $doneInM = if ($m.status -eq "done") { $count } else { 0 }
    }
    $tests = if ($m.PSObject.Properties.Name -contains "tests") { "$($m.tests)" } else { "—" }
    $cls = $statusClass[$m.status]
    [void]$rows.AppendLine("      <article class=""ms $cls"">")
    [void]$rows.AppendLine("        <header><span class=""id"">$($m.id)</span><b>$($m.name)</b><span class=""chip $cls"">$($statusText[$m.status])</span></header>")
    [void]$rows.AppendLine("        <p>$($m.summary)</p>")
    [void]$rows.AppendLine("        <footer><span>任务 <b>$doneInM / $count</b></span><span>测试 <b>$tests</b></span></footer>")
    [void]$rows.AppendLine("      </article>")
}

$taskSections = New-Object System.Text.StringBuilder
foreach ($m in $data.milestones) {
    if (-not ($m.PSObject.Properties.Name -contains "tasks" -and $m.tasks)) { continue }
    [void]$taskSections.AppendLine("  <h2>$($m.id) $($m.name) 任务明细</h2>")
    [void]$taskSections.AppendLine("  <table>")
    [void]$taskSections.AppendLine("    <thead><tr><th>#</th><th>任务</th><th>状态</th><th>提交</th><th>备注</th></tr></thead>")
    [void]$taskSections.AppendLine("    <tbody>")
    foreach ($t in $m.tasks) {
        $commits = ($t.commits -join " ")
        [void]$taskSections.AppendLine("      <tr>")
        [void]$taskSections.AppendLine("        <td class=""num"">$($t.id)</td>")
        [void]$taskSections.AppendLine("        <td class=""name"">$($t.name)</td>")
        [void]$taskSections.AppendLine("        <td>$($statusText[$t.status])</td>")
        [void]$taskSections.AppendLine("        <td class=""mono"">$commits</td>")
        [void]$taskSections.AppendLine("        <td class=""note"">$($t.note)</td>")
        [void]$taskSections.AppendLine("      </tr>")
    }
    [void]$taskSections.AppendLine("    </tbody>")
    [void]$taskSections.AppendLine("  </table>")
}

$html = @"
<!doctype html>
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
      最后更新 <b>$($data.updated)</b><br>
      当前里程碑 <b>$($data.currentMilestone)</b><br>
      完成度 <b>$doneTasks / $totalTasks</b>
    </div>
  </div>

  <div class="overall">
    <div class="line"><span>OVERALL</span><span>$pct%</span></div>
    <div class="bar"><i style="width:$pct%"></i></div>
  </div>

  <div class="msgrid">
$($rows.ToString())  </div>

$($taskSections.ToString())

  <div class="foot">
    本页由 <code>docs/progress.json</code> 生成：编辑 JSON 后运行 <code>scripts/build-progress.ps1</code>（Windows）或 <code>python3 scripts/build-progress.py</code>（Linux/macOS），会同时更新 <code>docs/PROGRESS.md</code> 与本页。<br>
    验证 Windows：<code>cd backend; .\mvnw.cmd test</code> · <code>demo\m1-demo.ps1</code><br>
    验证 Linux：<code>cd backend &amp;&amp; ./mvnw -B test</code> · <code>./demo/m1-demo.sh</code><br>
    生产路径：<code>docs/demo/m1-walkthrough.md</code>
  </div>
</body>
</html>
"@

$htmlPath = Join-Path $Root "docs\progress.html"
[IO.File]::WriteAllText($htmlPath, $html.Replace("@@", $tick), (New-Object Text.UTF8Encoding($false)))

Write-Host "generated:"
Write-Host "  $mdPath"
Write-Host "  $htmlPath"
Write-Host "progress: $doneTasks / $totalTasks ($pct%)"
