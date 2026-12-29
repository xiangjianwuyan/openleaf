param(
    [switch]$DryRun,
    [datetime]$RunAt = (Get-Date)
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$buildRoot = Join-Path $projectRoot 'build'
$reviewRoot = Join-Path $buildRoot 'daily-review'
$reportsRoot = Join-Path $projectRoot '报告'
$evidenceRoot = Join-Path $projectRoot 'validation\evidence'
$dayStart = $RunAt.Date
$dayEnd = $dayStart.AddDays(1)
$dateKey = $dayStart.ToString('yyyy-MM-dd')
$reportPath = Join-Path $reportsRoot "每日工作报告-$dateKey.md"
$evidencePath = Join-Path $evidenceRoot "daily-review-$dateKey.json"
$pausePath = Join-Path $reviewRoot "PAUSE-$dateKey.md"
$cutoff = $RunAt.AddDays(-30)
$buildPrefix = [IO.Path]::GetFullPath($buildRoot).TrimEnd('\') + '\'
$localTimeZone = [TimeZoneInfo]::Local

if (-not $DryRun -and (Test-Path -LiteralPath $reportPath)) {
    throw "Refusing to overwrite existing daily report: $reportPath"
}

function Get-ChangedFiles {
    $excluded = @('build', 'node_modules', '.gradle', '.kotlin', '.git')
    $pending = [Collections.Generic.Stack[string]]::new()
    $pending.Push($projectRoot)
    $found = [Collections.Generic.List[object]]::new()
    while ($pending.Count -gt 0) {
        $directory = $pending.Pop()
        foreach ($item in (Get-ChildItem -LiteralPath $directory -Force -ErrorAction SilentlyContinue)) {
            if ($item.PSIsContainer) {
                if ($item.Name -notin $excluded -and
                    -not ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
                    $pending.Push($item.FullName)
                }
            } elseif ($item.LastWriteTime -ge $dayStart -and $item.LastWriteTime -lt $dayEnd) {
                $found.Add([pscustomobject]@{
                    path = $item.FullName.Substring($projectRoot.Length).TrimStart('\')
                    bytes = [int64]$item.Length
                    lastWriteTime = $item.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss zzz')
                })
            }
        }
    }
    return @($found | Sort-Object path)
}

function Get-TodaysEvidence {
    if (-not (Test-Path -LiteralPath $evidenceRoot -PathType Container)) { return @() }
    $found = foreach ($file in (Get-ChildItem -LiteralPath $evidenceRoot -File -Filter '*.json' -ErrorAction SilentlyContinue)) {
        if ($file.LastWriteTime -lt $dayStart -or $file.LastWriteTime -ge $dayEnd) { continue }
        try {
            $data = Get-Content -LiteralPath $file.FullName -Raw | ConvertFrom-Json
            $statuses = @{}
            foreach ($check in @($data.checks)) {
                $status = [string]$check.status
                if (-not $status) { $status = 'UNSPECIFIED' }
                if (-not $statuses.ContainsKey($status)) { $statuses[$status] = 0 }
                $statuses[$status]++
            }
            [pscustomobject]@{
                path = $file.FullName.Substring($projectRoot.Length).TrimStart('\')
                statuses = $statuses
                error = ''
            }
        } catch {
            [pscustomobject]@{
                path = $file.FullName.Substring($projectRoot.Length).TrimStart('\')
                statuses = @{}
                error = $_.Exception.Message
            }
        }
    }
    return @($found)
}

function Get-GitSummary {
    $gitCommand = Get-Command git -ErrorAction SilentlyContinue
    if (-not $gitCommand) {
        return [pscustomobject]@{ available = $false; root = ''; status = @(); commits = @(); reason = 'git executable unavailable' }
    }
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $root = & $gitCommand.Source -C $projectRoot rev-parse --show-toplevel 2>$null
    $rootExitCode = $LASTEXITCODE
    if ($rootExitCode -ne 0) {
        $ErrorActionPreference = $oldPreference
        return [pscustomobject]@{ available = $false; root = ''; status = @(); commits = @(); reason = 'workspace has no accessible Git metadata' }
    }
    $status = @(& $gitCommand.Source -C $projectRoot status --short --untracked-files=all 2>$null)
    $since = $dayStart.ToString('yyyy-MM-dd HH:mm:ss')
    $until = $dayEnd.ToString('yyyy-MM-dd HH:mm:ss')
    $commits = @(& $gitCommand.Source -C $projectRoot log "--since=$since" "--until=$until" '--pretty=format:%h %s' 2>$null)
    $ErrorActionPreference = $oldPreference
    return [pscustomobject]@{
        available = $true; root = ([string]$root).Trim(); status = $status; commits = $commits; reason = ''
    }
}

$changedFiles = @(Get-ChangedFiles)
$todaysEvidence = @(Get-TodaysEvidence)
$git = Get-GitSummary

# build/ 运行产物自动轮换（规则见工作区 AGENTS.md）：由本脚本每日调用，不依赖代理。
$rotationScript = Join-Path $PSScriptRoot 'rotate-build-runs.ps1'
$rotation = & $rotationScript -Now $RunAt -DryRun:$DryRun -PassThru
$rotationResults = @($rotation.results)
$rotationActioned = @($rotationResults | Where-Object { $_.result -eq 'REMOVED' -or $_.result -eq 'NOT RUN (dry-run)' })
$rotationSkipped = @($rotationResults | Where-Object { $_.result -eq 'SKIPPED' })
$rotationFailures = @($rotationResults | Where-Object { $_.result -eq 'FAILED' }).Count
$rotationStatus = if ($DryRun) { 'NOT RUN' } elseif ($rotationFailures -gt 0) { 'FAIL' } else { 'PASS' }

$eligibleFiles = @(
    Get-ChildItem -LiteralPath $buildRoot -Filter '*.tmp' -File -Recurse -ErrorAction SilentlyContinue |
        Where-Object {
            $_.LastWriteTime -lt $cutoff -and
            -not ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) -and
            [IO.Path]::GetFullPath($_.FullName).StartsWith($buildPrefix, [StringComparison]::OrdinalIgnoreCase)
        } |
        Sort-Object FullName
)
$cleanup = [Collections.Generic.List[object]]::new()
foreach ($file in $eligibleFiles) {
    $entry = [pscustomobject]@{
        path = $file.FullName.Substring($projectRoot.Length).TrimStart('\')
        bytes = [int64]$file.Length
        lastWriteTime = $file.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss zzz')
        result = if ($DryRun) { 'NOT RUN (dry-run)' } else { 'REMOVED' }
        error = ''
    }
    if (-not $DryRun) {
        try {
            Remove-Item -LiteralPath $file.FullName -Force
        } catch {
            $entry.result = 'FAILED'
            $entry.error = $_.Exception.Message
        }
    }
    $cleanup.Add($entry)
}

$limitations = @(
    '本机脚本无法读取 Codex 对话、IDE 记录或未保存内容。'
    '文件修改时间只能作为工作线索，不能证明文件内容在今天发生变化，也不等于完整变更清单。'
    '脚本不会终止进程或中断正在运行的构建；暂停标记供项目工作流检查。'
)
if (-not $git.available) {
    $limitations += "工作区无可访问 Git 元数据：$($git.reason)。无法核实 diff、提交或未提交状态。"
}
if ($todaysEvidence.Count -eq 0) {
    $limitations += '没有检测到今天更新的 JSON 验证证据；没有据此推断产品测试通过。'
}
$limitations += 'build 运行产物轮换处理 build/ 直接 run 子目录的 work/、avd/、孤立 .gradle/.kotlin/.cxx、*.img/*.qcow2、installed-*.apk 与过期 apk/aab，空闲时清理共享 app/build，并在完整模式下清理超过空闲时限且无进程引用的 openleaf-ascii-qa-* 暂存副本（默认 D:\qa、C:\dev）；24 小时内有写入的 run 默认跳过，被占用的项目跳过并记录，不终止进程，不触及源码、报告与备份。'
if ($DryRun) {
    $limitations += '本次为 dry-run，没有删除文件、写报告、写机器证据或创建暂停标记。'
}

$fileLines = if ($changedFiles.Count -eq 0) {
    '- 未发现今天修改时间落在项目文件上的条目。'
} else {
    ($changedFiles | Select-Object -First 50 | ForEach-Object {
        '- `{0}`（{1:N0} bytes；mtime {2}）' -f $_.path, $_.bytes, $_.lastWriteTime
    }) -join "`n"
}
if ($changedFiles.Count -gt 50) {
    $fileLines += "`n- 另有 $($changedFiles.Count - 50) 项未展开；完整路径清单在机器证据 JSON 中。"
}

$evidenceLines = if ($todaysEvidence.Count -eq 0) {
    '- NOT RUN：没有今天更新的 JSON 验证证据。'
} else {
    ($todaysEvidence | ForEach-Object {
        $ev = $_
        $summary = if ($ev.statuses.Count -eq 0) { '未提供 checks 状态' } else {
            ($ev.statuses.Keys | Sort-Object | ForEach-Object { $key = $_; "$key=$($ev.statuses[$key])" }) -join ', '
        }
        $parseError = if ($ev.error) { "；JSON 读取失败：$($ev.error)" } else { '' }
        "- ``$($ev.path)``：$summary$parseError"
    }) -join "`n"
}

$cleanupLines = if ($cleanup.Count -eq 0) {
    '- PASS：未发现 `build/` 内超过 30 天的普通 `.tmp` 文件。'
} else {
    ($cleanup | ForEach-Object {
        $errorText = if ($_.error) { "；错误：$($_.error)" } else { '' }
        '- {0} `{1}`（{2:N0} bytes；mtime {3}）{4}' -f $_.result, $_.path, $_.bytes, $_.lastWriteTime, $errorText
    }) -join "`n"
}

$rotationSummary = if ($rotationResults.Count -eq 0) {
    '- 没有需要轮换的 run 产物。'
} else {
    '- 本次{0} {1} 项，合计 {2:N1} MB；跳过 {3} 项（其中活动 run {4} 个）；失败 {5} 项。' -f $(if ($DryRun) { '拟处理' } else { '已处理' }), $rotationActioned.Count, ([double]$rotation.plannedBytes / 1MB), $rotationSkipped.Count, $rotation.skippedActiveCount, $rotationFailures
}
$rotationLines = if ($rotationResults.Count -eq 0) {
    $rotationSummary
} else {
    $rotationDetail = ($rotationResults | ForEach-Object {
        $reasonText = if ($_.reason) { "；$($_.reason)" } else { '' }
        '- {0} `{1}`（{2}；{3:N1} MB{4}）' -f $_.result, $_.path, $_.kind, ([double]$_.bytes / 1MB), $reasonText
    }) -join "`n"
    "$rotationSummary`n`n$rotationDetail"
}

$gitLines = if ($git.available) {
    $commits = if ($git.commits.Count) { ($git.commits | ForEach-Object { "- $_" }) -join "`n" } else { '- 今天没有提交。' }
    $status = if ($git.status.Count) { ($git.status | ForEach-Object { "- ``$_``" }) -join "`n" } else { '- 工作树干净。' }
    "Git 根目录：``$($git.root)```n`n今天的提交：`n$commits`n`n当前工作树：`n$status"
} else {
    "BLOCKED：$($git.reason)"
}

$inventoryStatus = if ($git.available) { 'PASS' } else { 'BLOCKED' }
$evidenceStatus = if ($todaysEvidence.Count -gt 0) { 'PASS' } else { 'NOT RUN' }
$cleanupFailures = @($cleanup | Where-Object result -eq 'FAILED').Count
$cleanupStatus = if ($DryRun) { 'NOT RUN' } elseif ($cleanupFailures -gt 0) { 'FAIL' } else { 'PASS' }
$report = @"
# OpenLeaf 每日工作报告

- 日期：$dateKey（$($localTimeZone.StandardName)，$($localTimeZone.Id)；本机时间 $($RunAt.ToString('yyyy-MM-dd HH:mm:ss zzz'))）
- 生成方式：本机计划任务；不是 Codex 对话总结
- 工作区：``$projectRoot``

## 当日工作线索

今天有 $($changedFiles.Count) 个项目文件的修改时间落在当日范围；时间线索不等于已确认的代码变更。

$fileLines

## Git 与基线

$gitLines

## 当日已有验证证据

$evidenceLines

自动状态：工作区审计 **$inventoryStatus**；已有证据索引 **$evidenceStatus**。

## 过时临时文件清理

只处理 ``build/`` 内超过 30 天、绝对路径校验通过的普通 ``.tmp`` 文件。报告、源码、验证历史、资产、缓存和其他文件类型不在自动删除范围内。

$cleanupLines

自动状态：**$cleanupStatus**。

## build/ 运行产物轮换

按工作区 ``AGENTS.md`` 的磁盘治理规则（脚本 ``validation/rotate-build-runs.ps1``），清理 ``build/`` 各 run 目录内可重建的 ``work/``、``avd/``、孤立 ``.gradle``/``.kotlin``/``.cxx``、``*.img``/``*.qcow2``、``installed-*.apk`` 与过期 ``.apk``/``.aab``；空闲时清理共享 ``app/build``，完整模式下还清理超过空闲时限、无进程引用的 ``openleaf-ascii-qa-*`` 暂存副本；保护目录和最近 24 小时内有写入的 run 原样跳过，不触及源码、报告与备份。

$rotationLines

自动状态：**$rotationStatus**。

## 人工复盘补充

- 今日目标与完成情况：
- 未完成事项、阻塞与原因：
- 已验证事实 / 推测 / NOT RUN / BLOCKED：
- 下一步：

## 限制

$($limitations | ForEach-Object { "- $_" } | Out-String)
计划任务不运行产品测试，也不能从文件存在或旧记录推断通过。
"@

$checks = @(
    [pscustomobject]@{
        id = 'DAILY-01'; name = '工作区当日活动审计'; status = $inventoryStatus
        passed = if ($git.available) { 1 } else { $null }; failed = $null
        blockedReason = if ($git.available) { '' } else { $git.reason }; evidence = @($reportPath)
    },
    [pscustomobject]@{
        id = 'DAILY-02'; name = '当日验证证据索引'; status = $evidenceStatus
        passed = if ($todaysEvidence.Count) { $todaysEvidence.Count } else { $null }; failed = $null
        blockedReason = ''; evidence = @($todaysEvidence | ForEach-Object { $_.path })
    },
    [pscustomobject]@{
        id = 'DAILY-03'; name = 'build 临时文件清理'; status = $cleanupStatus
        passed = if ($cleanupStatus -eq 'PASS') { $cleanup.Count } else { $null }
        failed = if ($cleanupFailures) { $cleanupFailures } else { $null }
        blockedReason = ''; evidence = @($cleanup | ForEach-Object { $_.path })
    },
    [pscustomobject]@{
        id = 'DAILY-04'; name = 'build 运行产物轮换'; status = $rotationStatus
        passed = if ($rotationStatus -eq 'PASS') { $rotationActioned.Count } else { $null }
        failed = if ($rotationFailures) { $rotationFailures } else { $null }
        blockedReason = ''; evidence = @($rotationActioned | ForEach-Object { $_.path })
    }
)
# 日报只反映目录盘点与轮换；区分实际采集时间和报告所属日期，不伪造源码快照。
$machineEvidence = [ordered]@{
    schemaVersion = 1
    evidenceType = 'daily-review'
    date = $dateKey
    workspace = [ordered]@{
        path = $projectRoot; gitAvailable = [bool]$git.available; commitOrSnapshotId = ''
        snapshotAt = ''; checkedAt = [DateTimeOffset]::Now.ToString('o')
    }
    change = [ordered]@{
        goal = '每日工作区复盘、验证证据索引、受限临时文件清理和 build 运行产物轮换'
        expected = '记录当日可核实线索；23:00 后暂停新项目工作，文件整理默认 23:10 开始；build 运行产物按 AGENTS.md 轮换'
        actual = '本机文件时间清点、当天 validation/evidence JSON 索引与 build 运行产物轮换'
        rootCauseEvidence = ''
        files = @($changedFiles | ForEach-Object { $_.path })
    }
    environment = [ordered]@{
        os = [Environment]::OSVersion.VersionString; jdk = ''; node = ''; gradle = ''
        androidCompileSdk = ''; deviceModel = ''; androidApi = ''; adbSerial = ''
    }
    commands = @('本机计划任务执行 validation/daily-review.ps1', '由 daily-review.ps1 调用 validation/rotate-build-runs.ps1')
    checks = $checks
    artifacts = @()
    fixtures = @()
    limitations = $limitations
    release = [ordered]@{
        versionChanged = $false; schemaChanged = $false; permissionsChanged = $false
        dependenciesChanged = $false; published = $false
    }
    cleanup = @($cleanup)
    rotation = [ordered]@{
        script = 'validation/rotate-build-runs.ps1'
        activeWindowHours = $rotation.activeWindowHours
        apkRetentionDays = $rotation.apkRetentionDays
        processedRunCount = $rotation.processedRunCount
        plannedBytes = $rotation.plannedBytes
        removedBytes = $rotation.removedBytes
        failedCount = $rotation.failedCount
        skippedActiveCount = $rotation.skippedActiveCount
        qaIdleMinutes = $rotation.qaIdleMinutes
        qaCopiesRemoved = $rotation.qaCopiesRemoved
        items = @($rotationResults)
    }
}
$jsonText = $machineEvidence | ConvertTo-Json -Depth 12

if ($DryRun) {
    Write-Output 'DRY RUN — no files will be deleted or written.'
    Write-Output "Report path: $reportPath"
    Write-Output "Evidence path: $evidencePath"
    Write-Output "Pause marker: $pausePath"
    Write-Output "Changed-file count: $($changedFiles.Count)"
    Write-Output "Validation-evidence count: $($todaysEvidence.Count)"
    Write-Output "Eligible cleanup count: $($cleanup.Count)"
    Write-Output "Rotation actioned count: $($rotationActioned.Count) ($([math]::Round([double]$rotation.plannedBytes / 1MB, 1)) MB); skipped: $($rotationSkipped.Count) (active runs: $($rotation.skippedActiveCount)); failed: $rotationFailures"
    Write-Output "Git available: $($git.available)"
    $cleanup | Format-Table path, bytes, lastWriteTime, result -AutoSize | Out-String | Write-Output
    $rotationResults | Format-Table result, kind, bytes, path, reason -AutoSize | Out-String | Write-Output
    exit 0
}

$null = New-Item -ItemType Directory -Path $reviewRoot -Force
$null = New-Item -ItemType Directory -Path $reportsRoot -Force
$null = New-Item -ItemType Directory -Path $evidenceRoot -Force
$report | Set-Content -LiteralPath $reportPath -Encoding UTF8
$jsonText | Set-Content -LiteralPath $evidencePath -Encoding UTF8
@"
# OpenLeaf 当日暂停标记

日期：$dateKey（$($localTimeZone.StandardName)，$($localTimeZone.Id)）
复盘报告：$reportPath

23:00 复盘已启动，OpenLeaf 项目工作暂停。分散文件整理与目录治理默认于 23:10 开始；用户明确指定其他整理时间时按指定时间执行。此标记不会终止当前进程或正在运行的构建。
"@ | Set-Content -LiteralPath $pausePath -Encoding UTF8

Write-Output "Daily review completed: $reportPath"
Write-Output "Machine evidence: $evidencePath"
Write-Output "Pause marker: $pausePath"
