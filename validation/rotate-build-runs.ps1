<#
文件名：rotate-build-runs.ps1
所属模块：OpenLeaf / validation（本机目录治理）
文件职责：按工作区 AGENTS.md 的磁盘治理规则：
          1) 清理 build/ 各 run 目录中可重建的运行产物（work/、avd/、*.img、*.qcow2、
             run 内孤立 .gradle/.kotlin/.cxx、installed-*.apk 与过期/多余的 .apk/.aab）；
          2) 空闲时清理共享的 app/build（Gradle 中间产物）；
          3) 完整模式下清理超过空闲时限且无进程引用的 openleaf-ascii-qa-* 暂存副本（QA 根目录可配）。
          由 daily-review.ps1 在每日 23:00 自动调用，不依赖代理；也可在任务收尾时用 -RunName 指定本次 run 单独调用。
说明：
  - build/ 只处理直接子目录，逐个校验绝对路径、跳过重解析点（联接）。
  - 最近 24 小时内有文件写入的 run 视为可能在用，默认跳过；-RunName 显式指定时可越过该保护。
  - 含 work/、avd/ 等目标的目录按整体删除；其他位置的 .img/.qcow2 逐个删除。
  - .apk/.aab：installed-*.apk 永远优先删除；其余按 run 最新文件早于 7 天则全删，否则保留最新 1 个。
  - QA 副本只删“超过 -QaIdleMinutes 无写入且进程命令行未引用”的目录，删除时只删联接本身不跟随。
  - 报告、截图、JSON/XML/TXT/LOG 等证据小文件不在删除范围；失败项记录后继续，不终止进程。
#>
[CmdletBinding()]
param(
    [switch]$DryRun,
    [datetime]$Now = (Get-Date),
    # 只处理指定的 run 目录名；为空时处理 build/ 下全部符合规则的 run 目录。
    [string]$RunName = '',
    # 仅用于测试或脚本化调用时替换项目根；默认取本脚本上一级目录（OpenLeaf 项目根）。
    [string]$ProjectRoot = '',
    # 返回结构化结果对象而非打印文本，供 daily-review.ps1 汇总。
    [switch]$PassThru,
    # QA 暂存副本根目录（只匹配其下 openleaf-ascii-qa-*）；仅在未指定 -RunName 的完整模式下清理。
    [string[]]$QaRoots = @('D:\qa', 'C:\dev'),
    # QA 副本无进程引用且最近写入超过该分钟数才清理（默认 60 分钟）。
    [int]$QaIdleMinutes = 60,
    # 共享 app/build 无写入超过该分钟数且无 java 进程时才清理（默认 10 分钟）。
    [int]$AppBuildIdleMinutes = 10,
    # 仅供测试/特殊排障：忽略运行中的 java 进程直接处理 app/build。
    [switch]$IgnoreJavaProcesses
)

$ErrorActionPreference = 'Stop'
$script:DryRun = [bool]$DryRun
$script:Now = $Now
$script:ActiveWindowHours = 24
$script:ApkRetentionDays = 7
$script:QaRoots = $QaRoots
$script:QaIdleMinutes = $QaIdleMinutes
$script:AppBuildIdleMinutes = $AppBuildIdleMinutes
$script:IgnoreJavaProcesses = [bool]$IgnoreJavaProcesses
$script:RunName = $RunName
$script:QaCopiesRemoved = 0
$script:Results = [Collections.Generic.List[object]]::new()

if ($ProjectRoot) {
    $script:Root = (Resolve-Path -LiteralPath $ProjectRoot).Path
} else {
    $script:Root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
}
$script:RootPrefix = $script:Root.TrimEnd('\') + '\'
$buildRoot = Join-Path $script:Root 'build'
$buildPrefix = [IO.Path]::GetFullPath($buildRoot).TrimEnd('\') + '\'

# 不属于「run 目录」或明确要保留的目录名（与 AGENTS.md 的保护清单一致）。
$protectedRunPatterns = @(
    'daily-review',
    'backup-*',
    'release-candidate*',
    'lane-apk*',
    'android-gradle-home',
    'snapshot-guard-gradle-home'
)

function Test-ProtectedRunName {
    param([string]$Name)
    foreach ($pattern in $protectedRunPatterns) {
        if ($Name -like $pattern) { return $true }
    }
    return $false
}

function Get-RelativePath {
    param([string]$FullName)
    $full = [IO.Path]::GetFullPath($FullName)
    if ($full.StartsWith($script:RootPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        return $full.Substring($script:RootPrefix.Length)
    }
    return $full
}

function New-RotationRecord {
    param([string]$Run, [string]$Kind, [string]$Path, [int64]$Bytes, [string]$Result, [string]$Reason = '')
    [pscustomobject]@{
        run    = $Run
        kind   = $Kind
        path   = $Path
        bytes  = $Bytes
        result = $Result
        reason = $Reason
    }
}

function To-LongPath {
    param([string]$Path)
    $full = [IO.Path]::GetFullPath($Path)
    if ($full.StartsWith('\\?\')) { return $full }
    if ($full.StartsWith('\\')) { return '\\?\UNC\' + $full.Substring(2) }
    return '\\?\' + $full
}

# 安全删除目录树（用于含 node_modules 联接的 QA worktree）：遇到重解析点只删链接本身、不跟随目标；
# 清理只读属性并使用长路径前缀，避免超过 260 字符的构建缓存路径删除失败。
function Remove-TreeSafely {
    param([string]$Path)
    $lp = To-LongPath $Path
    $attr = [IO.File]::GetAttributes($lp)
    if ($attr -band [IO.FileAttributes]::ReparsePoint) {
        if ($attr -band [IO.FileAttributes]::Directory) { [IO.Directory]::Delete($lp, $false) } else { [IO.File]::Delete($lp) }
        return
    }
    if ($attr -band [IO.FileAttributes]::Directory) {
        foreach ($entry in [IO.Directory]::EnumerateFileSystemEntries($lp)) { Remove-TreeSafely $entry }
        [IO.Directory]::Delete($lp, $false)
    } else {
        [IO.File]::SetAttributes($lp, [IO.FileAttributes]::Normal)
        [IO.File]::Delete($lp)
    }
}

# 清理 QA 暂存副本：只处理指定根下的 openleaf-ascii-qa-*；跳过进程命令行引用与最近有写入的目录。
function Invoke-QaCopyRotation {
    if ($script:RunName) { return }
    $cmdText = ''
    try {
        $cmdText = (@(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | ForEach-Object { [string]$_.CommandLine }) -join "`n")
    } catch { $cmdText = '' }
    foreach ($root in @($script:QaRoots)) {
        if (-not (Test-Path -LiteralPath $root -PathType Container)) { continue }
        $dirs = @(Get-ChildItem -LiteralPath $root -Force -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -like 'openleaf-ascii-qa-*' })
        foreach ($d in $dirs) {
            if ($d.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
            $files = @(Get-RunFiles $d.FullName)
            [int64]$totalBytes = 0
            $newest = $null
            foreach ($f in $files) {
                $totalBytes += $f.Length
                if ($null -eq $newest -or $f.LastWriteTime -gt $newest) { $newest = $f.LastWriteTime }
            }
            $rel = Get-RelativePath $d.FullName
            if ($cmdText -and $cmdText.Contains($d.Name)) {
                $script:Results.Add((New-RotationRecord -Run $d.Name -Kind 'qa-copy' -Path $rel -Bytes $totalBytes -Result 'SKIPPED' -Reason '有运行中的进程命令行引用该副本'))
                continue
            }
            if ($null -ne $newest -and $newest -gt $script:Now.AddMinutes(-$script:QaIdleMinutes)) {
                $script:Results.Add((New-RotationRecord -Run $d.Name -Kind 'qa-copy' -Path $rel -Bytes $totalBytes -Result 'SKIPPED' -Reason ("最近 {0} 分钟内有文件写入（最新 {1:yyyy-MM-dd HH:mm}）" -f $script:QaIdleMinutes, $newest)))
                continue
            }
            if ($script:DryRun) {
                $script:Results.Add((New-RotationRecord -Run $d.Name -Kind 'qa-copy' -Path $rel -Bytes $totalBytes -Result 'NOT RUN (dry-run)'))
                continue
            }
            try {
                Remove-TreeSafely $d.FullName
                $script:Results.Add((New-RotationRecord -Run $d.Name -Kind 'qa-copy' -Path $rel -Bytes $totalBytes -Result 'REMOVED'))
                $script:QaCopiesRemoved++
            } catch {
                $script:Results.Add((New-RotationRecord -Run $d.Name -Kind 'qa-copy' -Path $rel -Bytes $totalBytes -Result 'FAILED' -Reason $_.Exception.Message))
            }
        }
    }
}

# 清理共享的 app/build：仅在没有 java/javaw 进程且最近无写入时执行，避免打断正在构建的任务。
function Invoke-AppBuildCleanup {
    $appBuild = Join-Path $script:Root 'app\build'
    if (-not (Test-Path -LiteralPath $appBuild -PathType Container)) { return }
    $files = @(Get-RunFiles $appBuild)
    [int64]$totalBytes = 0
    $newest = $null
    foreach ($f in $files) {
        $totalBytes += $f.Length
        if ($null -eq $newest -or $f.LastWriteTime -gt $newest) { $newest = $f.LastWriteTime }
    }
    $rel = Get-RelativePath $appBuild
    $javaCount = if ($script:IgnoreJavaProcesses) { 0 } else { @(Get-Process -Name 'java', 'javaw' -ErrorAction SilentlyContinue).Count }
    if ($javaCount -gt 0) {
        $script:Results.Add((New-RotationRecord -Run '(project)' -Kind 'app-build' -Path $rel -Bytes $totalBytes -Result 'SKIPPED' -Reason ("检测到运行中的 java 进程 x{0}，暂不清理共享 app/build" -f $javaCount)))
        return
    }
    # 完整模式（每日 23:00）要求最近无写入；任务收尾 -RunName 刚编完即清，不再等空闲分钟数。
    if (-not $script:RunName -and $null -ne $newest -and $newest -gt $script:Now.AddMinutes(-$script:AppBuildIdleMinutes)) {
        $script:Results.Add((New-RotationRecord -Run '(project)' -Kind 'app-build' -Path $rel -Bytes $totalBytes -Result 'SKIPPED' -Reason ("最近 {0} 分钟内有文件写入（最新 {1:yyyy-MM-dd HH:mm}）" -f $script:AppBuildIdleMinutes, $newest)))
        return
    }
    Invoke-DirectoryRemoval -RunName '(project)' -Kind 'app-build' -DirPath $appBuild -Bytes $totalBytes
}

# 判断目录树内是否存在任何重解析点（联接/符号链接）。删除含联接的目录前必须拦截，
# 避免递归删除时顺着链接删到 build/ 之外。Get-ChildItem 不递归进入链接，仅逐层检查属性。
function Test-ContainsReparsePoint {
    param([string]$DirPath)
    $stack = [Collections.Generic.Stack[string]]::new()
    $stack.Push($DirPath)
    while ($stack.Count -gt 0) {
        $current = $stack.Pop()
        foreach ($child in @(Get-ChildItem -LiteralPath $current -Force -Directory -ErrorAction SilentlyContinue)) {
            if ($child.Attributes -band [IO.FileAttributes]::ReparsePoint) { return $true }
            $stack.Push($child.FullName)
        }
    }
    return $false
}

# 收集 run 目录内全部普通文件；不跟随、不统计重解析点目录与链接文件。
function Get-RunFiles {
    param([string]$RunPath)
    $list = [Collections.Generic.List[IO.FileInfo]]::new()
    $stack = [Collections.Generic.Stack[string]]::new()
    $stack.Push($RunPath)
    while ($stack.Count -gt 0) {
        $current = $stack.Pop()
        foreach ($child in @(Get-ChildItem -LiteralPath $current -Force -ErrorAction SilentlyContinue)) {
            if ($child -is [IO.DirectoryInfo]) {
                if ($child.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
                $stack.Push($child.FullName)
            } else {
                if ($child.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
                $list.Add($child)
            }
        }
    }
    return $list.ToArray()
}

function Invoke-FileRemoval {
    param([string]$RunName, [string]$Kind, [IO.FileInfo]$File)
    $rel = Get-RelativePath $File.FullName
    if ($script:DryRun) {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $File.Length -Result 'NOT RUN (dry-run)'))
        return
    }
    try {
        Remove-Item -LiteralPath $File.FullName -Force -ErrorAction Stop
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $File.Length -Result 'REMOVED'))
    } catch {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $File.Length -Result 'FAILED' -Reason $_.Exception.Message))
    }
}

function Invoke-DirectoryRemoval {
    param([string]$RunName, [string]$Kind, [string]$DirPath, [int64]$Bytes)
    $rel = Get-RelativePath $DirPath
    $item = Get-Item -LiteralPath $DirPath -Force -ErrorAction SilentlyContinue
    if ($null -eq $item) { return }
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $Bytes -Result 'SKIPPED' -Reason '目录本身是联接/重解析点，不跟随'))
        return
    }
    if (Test-ContainsReparsePoint $DirPath) {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $Bytes -Result 'SKIPPED' -Reason '目录树内含联接/重解析点，不递归删除'))
        return
    }
    if ($script:DryRun) {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $Bytes -Result 'NOT RUN (dry-run)'))
        return
    }
    try {
        Remove-Item -LiteralPath $DirPath -Recurse -Force -ErrorAction Stop
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $Bytes -Result 'REMOVED'))
    } catch {
        $script:Results.Add((New-RotationRecord -Run $RunName -Kind $Kind -Path $rel -Bytes $Bytes -Result 'FAILED' -Reason $_.Exception.Message))
    }
}

function Invoke-RunRotation {
    param([IO.DirectoryInfo]$RunDir, [bool]$BypassActiveGuard)
    $runName = $RunDir.Name
    $files = @(Get-RunFiles $RunDir.FullName)
    [int64]$totalBytes = 0
    $newest = $null
    foreach ($f in $files) {
        $totalBytes += $f.Length
        if ($null -eq $newest -or $f.LastWriteTime -gt $newest) { $newest = $f.LastWriteTime }
    }

    # 活跃保护：最近 24 小时内有写入的 run 不自动清理，避免中断正在运行的构建或模拟器。
    $activeCutoff = $script:Now.AddHours(-$script:ActiveWindowHours)
    if (-not $BypassActiveGuard -and $null -ne $newest -and $newest -gt $activeCutoff) {
        $script:Results.Add((New-RotationRecord -Run $runName -Kind 'run-active' -Path (Get-RelativePath $RunDir.FullName) -Bytes $totalBytes -Result 'SKIPPED' -Reason ("最近 {0} 小时内有文件写入（最新 {1:yyyy-MM-dd HH:mm}），下一轮再处理" -f $script:ActiveWindowHours, $newest)))
        return
    }

    $workDir = Join-Path $RunDir.FullName 'work'
    $avdDir = Join-Path $RunDir.FullName 'avd'
    $workPrefix = [IO.Path]::GetFullPath($workDir).TrimEnd('\') + '\'
    $avdPrefix = [IO.Path]::GetFullPath($avdDir).TrimEnd('\') + '\'

    # 1) work/、avd/ 及 run 内孤立的 .gradle/.kotlin/.cxx：整目录删除。
    $dirEntries = @(
        [pscustomobject]@{ Kind = 'work-dir'; Path = $workDir; Prefix = $workPrefix },
        [pscustomobject]@{ Kind = 'avd-dir'; Path = $avdDir; Prefix = $avdPrefix }
    )
    $staleCachePrefixes = [Collections.Generic.List[string]]::new()
    foreach ($name in @('.gradle', '.kotlin', '.cxx')) {
        $p = Join-Path $RunDir.FullName $name
        $pref = [IO.Path]::GetFullPath($p).TrimEnd('\') + '\'
        $staleCachePrefixes.Add($pref)
        $dirEntries += [pscustomobject]@{ Kind = 'stale-cache'; Path = $p; Prefix = $pref }
    }
    foreach ($entry in $dirEntries) {
        if (-not (Test-Path -LiteralPath $entry.Path -PathType Container)) { continue }
        [int64]$dirBytes = 0
        foreach ($f in $files) {
            if ($f.FullName.StartsWith($entry.Prefix, [StringComparison]::OrdinalIgnoreCase)) { $dirBytes += $f.Length }
        }
        Invoke-DirectoryRemoval -RunName $runName -Kind $entry.Kind -DirPath $entry.Path -Bytes $dirBytes
    }

    # 2) 已整目录处理的路径不再按文件处理；其余 .img/.qcow2 全删，*.apk/*.aab 按保留策略处理。
    $handled = @($workPrefix, $avdPrefix) + @($staleCachePrefixes)
    $remaining = @($files | Where-Object {
            $full = $_.FullName
            $keepFile = $true
            foreach ($prefix in $handled) {
                if ($full.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { $keepFile = $false; break }
            }
            $keepFile
        })

    foreach ($f in @($remaining | Where-Object { $_.Extension -in @('.img', '.qcow2') })) {
        Invoke-FileRemoval -RunName $runName -Kind 'image' -File $f
    }

    $apks = @($remaining | Where-Object { $_.Extension -in @('.apk', '.aab') })
    if ($apks.Count -gt 0) {
        $staleCutoff = $script:Now.AddDays(-$script:ApkRetentionDays)
        $runIsStale = ($null -ne $newest -and $newest -lt $staleCutoff)
        $installedApks = @($apks | Where-Object { $_.Name -match '(?i)installed' })
        $regularApks = @($apks | Where-Object { $_.Name -notmatch '(?i)installed' })
        $apkTargets = [Collections.Generic.List[object]]::new()
        if ($runIsStale) {
            foreach ($f in $apks) { $apkTargets.Add($f) }
        } elseif ($regularApks.Count -gt 0) {
            # installed-*.apk 是安装留档副本，优先清理；常规 APK 只保留最新 1 个。
            $keep = $regularApks | Sort-Object @{ Expression = 'LastWriteTime'; Descending = $true }, @{ Expression = 'Length'; Descending = $true } | Select-Object -First 1
            foreach ($f in $installedApks) { $apkTargets.Add($f) }
            foreach ($f in $regularApks) { if ($f.FullName -ne $keep.FullName) { $apkTargets.Add($f) } }
        } else {
            # 只有 installed-*.apk 时保留最新 1 个，避免把该 run 唯一 APK 删光。
            $keep = $installedApks | Sort-Object @{ Expression = 'LastWriteTime'; Descending = $true }, @{ Expression = 'Length'; Descending = $true } | Select-Object -First 1
            foreach ($f in $installedApks) { if ($f.FullName -ne $keep.FullName) { $apkTargets.Add($f) } }
        }
        foreach ($f in $apkTargets) {
            $kind = if ($f.Name -match '(?i)installed') { 'installed-apk' } else { 'apk' }
            Invoke-FileRemoval -RunName $runName -Kind $kind -File $f
        }
    }
}

$runDirs = @()
if ($RunName) {
    # 指定单个 run 时只接受 build/ 下的直接子目录名，防止路径穿越；受保护目录一律拒绝。
    if ($RunName -match '[\\/]' -or $RunName -in @('.', '..')) {
        throw "无效的 RunName：$RunName"
    }
    if (Test-ProtectedRunName $RunName) {
        throw "目录 $RunName 属于保护目录，拒绝轮换。"
    }
    $candidate = Join-Path $buildRoot $RunName
    if (-not (Test-Path -LiteralPath $candidate -PathType Container)) {
        throw "run 目录不存在：$candidate"
    }
    $runDirs = @(Get-Item -LiteralPath $candidate -Force)
} elseif (Test-Path -LiteralPath $buildRoot -PathType Container) {
    foreach ($d in @(Get-ChildItem -LiteralPath $buildRoot -Force -Directory -ErrorAction SilentlyContinue)) {
        if ($d.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
        if (Test-ProtectedRunName $d.Name) { continue }
        $runDirs += $d
    }
}

$bypassActiveGuard = [bool]$RunName
foreach ($runDir in $runDirs) {
    $full = [IO.Path]::GetFullPath($runDir.FullName)
    if (-not $full.StartsWith($buildPrefix, [StringComparison]::OrdinalIgnoreCase)) { continue }
    Invoke-RunRotation -RunDir $runDir -BypassActiveGuard $bypassActiveGuard
}

# 共享 app/build（两种模式都尝试；内部有运行中 java 与空闲时间保护）。
Invoke-AppBuildCleanup

# QA 暂存副本（仅完整模式生效；-RunName 收尾不动 QA 根）。
Invoke-QaCopyRotation
if ($script:QaCopiesRemoved -gt 0 -and -not $script:DryRun) {
    try { & git.exe -C $script:Root worktree prune 2>$null | Out-Null } catch {}
}

$actioned = @($script:Results | Where-Object { $_.result -in @('REMOVED', 'NOT RUN (dry-run)') })
$removed = @($script:Results | Where-Object { $_.result -eq 'REMOVED' })
$failed = @($script:Results | Where-Object { $_.result -eq 'FAILED' })
$skipped = @($script:Results | Where-Object { $_.result -eq 'SKIPPED' })
$plannedBytes = [int64]0
foreach ($r in $actioned) { $plannedBytes += [int64]$r.bytes }
$removedBytes = [int64]0
foreach ($r in $removed) { $removedBytes += [int64]$r.bytes }

$summary = [pscustomobject]@{
    script             = 'validation/rotate-build-runs.ps1'
    ranAt              = $script:Now.ToString('yyyy-MM-dd HH:mm:ss zzz')
    dryRun             = $script:DryRun
    activeWindowHours  = $script:ActiveWindowHours
    apkRetentionDays   = $script:ApkRetentionDays
    processedRunCount  = @($runDirs).Count
    actionedCount      = $actioned.Count
    plannedBytes       = $plannedBytes
    removedCount       = $removed.Count
    removedBytes       = $removedBytes
    failedCount        = $failed.Count
    skippedCount       = $skipped.Count
    skippedActiveCount = @($skipped | Where-Object { $_.kind -eq 'run-active' }).Count
    qaIdleMinutes      = $script:QaIdleMinutes
    qaCopiesRemoved    = $script:QaCopiesRemoved
    results            = @($script:Results)
}

if (-not $PassThru) {
    $mode = if ($script:DryRun) { 'DRY RUN（不删除文件）' } else { '执行' }
    Write-Output ("build 运行产物轮换：{0}；时间 {1}；扫描 run 目录 {2} 个" -f $mode, $summary.ranAt, $summary.processedRunCount)
    foreach ($r in $script:Results) {
        $reason = if ($r.reason) { "；$($r.reason)" } else { '' }
        Write-Output ("[{0}] {1}  {2:N1} MB  {3}{4}" -f $r.result, $r.kind, ([double]$r.bytes / 1MB), $r.path, $reason)
    }
    Write-Output ("合计：处理 {0} 项 / {1:N1} MB；跳过 {2} 项（活动 run {3} 个）；失败 {4} 项" -f $summary.actionedCount, ($summary.plannedBytes / 1MB), $summary.skippedCount, $summary.skippedActiveCount, $summary.failedCount)
    exit 0
}
return $summary
