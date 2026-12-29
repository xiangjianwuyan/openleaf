# 文件名：build-current-ascii-android.ps1
# 模块：Android QA 构建辅助
# 职责：用 git worktree 把当前工作树（含未提交修改/未跟踪文件）快照到 ASCII 路径，
#       联接 node_modules 复用依赖，按目标 ABI 构建隔离 QA APK 并校验原生库。

param(
    # 本地 QA 目标 ABI：模拟器用 x86_64，真机用 arm64-v8a。
    [ValidateSet('x86_64', 'arm64-v8a', 'armeabi-v7a', 'x86')]
    [string]$TargetAbi = 'x86_64',
    # 成功后移除 worktree（用于临时验证）；默认保留供安装 APK 与排查。
    [switch]$CleanupOnSuccess,
    # 仅核对源文件与独立工作树，不调用 Gradle，也不创建依赖联接。
    [switch]$SnapshotOnly,
    # 需要开 MOBI 时才补编、验库；普通包维持既有 ABI 和运行库要求。
    [switch]$RequireMobi,
    # 额外的空间要求只能提高门槛，不能降低 D 盘 50 GiB、其他目标盘 15 GiB 的下限。
    [ValidateRange(0, 2147483647)]
    [int]$MinFreeGB = 15
)

$ErrorActionPreference = 'Stop'
if ($SnapshotOnly -and $RequireMobi) { throw '不能在仅核对快照时请求 MOBI 构建验收。' }

# 在创建暂存目录前逐盘检查，避免读盘失败时把未知空间误判成足够。
function Assert-BuildDriveSpace {
    param([string]$DriveLetter, [int]$RequestedGB)
    $floorGB = if ($DriveLetter -eq 'D') { 50 } else { 15 }
    $requiredGB = [Math]::Max($floorGB, $RequestedGB)
    $driveInfo = Get-PSDrive -Name $DriveLetter -PSProvider FileSystem -ErrorAction SilentlyContinue
    if ($null -eq $driveInfo -or $null -eq $driveInfo.Free) {
        throw "无法读取磁盘 ${DriveLetter}: 可用空间，已停止构建。"
    }
    if ($driveInfo.Free -lt ([int64]$requiredGB * 1GB)) {
        $freeGB = [math]::Round($driveInfo.Free / 1GB, 2)
        throw ("磁盘 {0}: 可用 {1} GiB 低于构建门槛 {2} GiB；请先运行 validation/rotate-build-runs.ps1 清理空闲 run/QA 副本后再启动。" -f $DriveLetter, $freeGB, $requiredGB)
    }
}

# 统一封装 git 调用：保留退出码与输出，避免 native stderr 在 ErrorActionPreference=Stop 时抛异常。
function Invoke-Git {
    param([string[]]$Arguments)
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $out = @(& git.exe @Arguments 2>&1 | ForEach-Object { $_.ToString() })
    $code = $LASTEXITCODE
    $ErrorActionPreference = $old
    [pscustomobject]@{ ExitCode = $code; Output = @($out) }
}

# 安全删除目录树：重解析点（如 node_modules 联接）只删链接本身，不跟随目标；支持长路径与只读文件。
function Remove-PathSafely {
    param([string]$Path)
    $full = [IO.Path]::GetFullPath($Path)
    $lp = if ($full.StartsWith('\\?\')) { $full } elseif ($full.StartsWith('\\')) { '\\?\UNC\' + $full.Substring(2) } else { '\\?\' + $full }
    $attr = [IO.File]::GetAttributes($lp)
    if ($attr -band [IO.FileAttributes]::ReparsePoint) {
        if ($attr -band [IO.FileAttributes]::Directory) { [IO.Directory]::Delete($lp, $false) } else { [IO.File]::Delete($lp) }
        return
    }
    if ($attr -band [IO.FileAttributes]::Directory) {
        foreach ($entry in [IO.Directory]::EnumerateFileSystemEntries($lp)) { Remove-PathSafely $entry }
        [IO.Directory]::Delete($lp, $false)
    } else {
        [IO.File]::SetAttributes($lp, [IO.FileAttributes]::Normal)
        [IO.File]::Delete($lp)
    }
}

$source = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$sdk = 'D:\Android\Sdk'
$javaHome = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
$gradleHome = 'D:\Android\gradle-home'
$androidUserHome = 'D:\Android\.android'
$tempRoot = 'D:\qa\tmp'
$runName = 'openleaf-ascii-qa-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
$destination = Join-Path 'D:\qa' $runName
$manifestTool = Join-Path $PSScriptRoot 'workspace_manifest.py'

# 只在已核实的独立工作树中运行。NDK 的中间文件和库都留在 build/，不向源码树补文件。
function New-QaMobiLibrary {
    param([string]$Stage, [string]$Abi)
    $main = Join-Path $Stage 'app\src\main'
    $prebuilt = Join-Path $main "jniLibs\$Abi\libopenleafmobi.so"
    if (Test-Path -LiteralPath $prebuilt -PathType Leaf) {
        if ((Get-Item -LiteralPath $prebuilt).Length -eq 0) { throw "Empty MOBI prebuilt: $prebuilt" }
        Write-Host "MOBI prebuilt: $Abi"
        return
    }
    $libs = Join-Path $Stage 'build\mobi-lib'
    $ndk = Join-Path $sdk 'ndk\27.0.12077973\ndk-build.cmd'
    & $ndk -j2 "NDK_PROJECT_PATH=$main" "APP_BUILD_SCRIPT=$main\cpp\Android.mk" `
        "NDK_APPLICATION_MK=$main\cpp\Application.mk" "APP_ABI=$Abi" `
        "NDK_OUT=$Stage\build\mobi-obj" "NDK_LIBS_OUT=$libs" 2>&1 |
        ForEach-Object { Write-Host ([string]$_) }
    $lib = Join-Path $libs "$Abi\libopenleafmobi.so"
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $lib -PathType Leaf) -or
            (Get-Item -LiteralPath $lib).Length -eq 0) {
        throw "MOBI build failed: $lib"
    }
    return @('--init-script', (Join-Path $Stage 'validation\mobi-qa.init.gradle'))
}

# 采集、暂存和构建完成三个节点共用同一份清单；任何差异都会中止本轮。
function Invoke-WorkspaceManifest {
    param([string]$Action)
    $options = @($Action, '--run', $runName, '--abi', $TargetAbi)
    if ($Action -ne 'capture') { $options += @('--stage', $destination) }
    & python -B -X utf8 $manifestTool @options
    if ($LASTEXITCODE -ne 0) { throw "工作树清单 $Action 失败，退出码 $LASTEXITCODE。" }
}

$requiredPaths = @(
    (Join-Path $sdk 'platforms\android-37.0\android.jar'),
    (Join-Path $sdk 'build-tools\37.0.0\aapt2.exe'),
    (Join-Path $sdk 'ndk\27.0.12077973'),
    (Join-Path $sdk 'cmake\3.22.1\bin\cmake.exe'),
    (Join-Path $javaHome 'bin\java.exe'),
    $gradleHome,
    $androidUserHome,
    $tempRoot,
    (Join-Path $source 'gradlew.bat'),
    (Join-Path $source 'node_modules')
)
if ($SnapshotOnly) { $requiredPaths = @($tempRoot) }
$requiredPaths += $manifestTool
$missingPaths = @($requiredPaths | Where-Object { -not (Test-Path -LiteralPath $_) })
if ($missingPaths.Count -gt 0) {
    throw "Android ASCII build configuration is incomplete:`n$($missingPaths -join "`n")"
}

if (Test-Path -LiteralPath $destination) {
    throw "Refusing to overwrite an existing staging directory: $destination"
}

# 暂存、缓存与临时目录可能共盘，按实际写入盘去重。
$buildDrives = @($destination, $gradleHome, $tempRoot, $androidUserHome) |
    ForEach-Object { [IO.Path]::GetPathRoot($_).TrimEnd('\').TrimEnd(':') } |
    Sort-Object -Unique
foreach ($driveLetter in $buildDrives) {
    Assert-BuildDriveSpace -DriveLetter $driveLetter -RequestedGB $MinFreeGB
}

$head = Invoke-Git @('-C', $source, 'rev-parse', '--verify', 'HEAD')
$baseCommit = if ($head.Output.Count -gt 0) { ([string]$head.Output[0]).Trim() } else { '' }
if ($head.ExitCode -ne 0 -or -not $baseCommit) {
    throw "Cannot resolve Git HEAD for the current working tree: $source"
}

# 在复制前固定输入；仅核对快照时不改变调用者的工具链环境。
if (-not $SnapshotOnly) { $env:JAVA_HOME = $javaHome }
Invoke-WorkspaceManifest 'capture'

# 1) 建独立 worktree（共享对象库，仅检出源码，不再整份复制 .tools/.superpowers/node_modules）。
$addResult = Invoke-Git @('-C', $source, 'worktree', 'add', '--detach', $destination, $baseCommit)
if ($addResult.ExitCode -ne 0) {
    throw "git worktree add failed (exit $($addResult.ExitCode)): $destination`n$($addResult.Output -join "`n")"
}
$worktreeCreated = $true

try {
    # 2) 把主工作区的未提交修改（含暂存/未暂存、二进制 diff）应用到 worktree。
    $patchFile = Join-Path $tempRoot ('openleaf-qa-' + [Guid]::NewGuid().ToString('N') + '.patch')
    $diffResult = Invoke-Git @('-C', $source, 'diff', 'HEAD', '--binary', "--output=$patchFile")
    if ($diffResult.ExitCode -ne 0) { throw "git diff HEAD failed while snapshotting the working tree.`n$($diffResult.Output -join "`n")" }
    if ((Test-Path -LiteralPath $patchFile) -and (Get-Item -LiteralPath $patchFile).Length -gt 0) {
        $applyResult = Invoke-Git @('-C', $destination, 'apply', '--binary', '--whitespace=nowarn', $patchFile)
        if ($applyResult.ExitCode -ne 0) { throw "git apply failed: cannot apply working-tree changes to $destination`n$($applyResult.Output -join "`n")" }
    }
    if (Test-Path -LiteralPath $patchFile) { [IO.File]::Delete($patchFile) }

    # 3) 只同步清单中的未跟踪输入，分别核对暂存区和原目录。
    Invoke-WorkspaceManifest 'stage'
    Write-Output "QA worktree ready: $destination (base $baseCommit, target ABI: $TargetAbi)"
    if (-not $SnapshotOnly) {
        # 4) node_modules 用联接复用主工作区依赖，避免每次复制约 180 MB。
        $null = New-Item -ItemType Junction -Path (Join-Path $destination 'node_modules') -Target (Join-Path $source 'node_modules')

        $env:ANDROID_HOME = $sdk
        $env:ANDROID_SDK_ROOT = $sdk
        $env:GRADLE_USER_HOME = $gradleHome
        $env:ANDROID_USER_HOME = $androidUserHome
        $env:TEMP = $tempRoot
        $env:TMP = $tempRoot

        # 在原工程解析真实依赖，规避 Metro 跨工作树联接解析。清单同时约束原工程与暂存输入。
        & python -B -X utf8 (Join-Path $PSScriptRoot 'check_rn_bundle.py')
        if ($LASTEXITCODE -ne 0) { throw "RN bundle validation failed before Gradle: $destination" }

        Push-Location $destination
        try {
            # PS 5.1 下 native stderr 在 ErrorActionPreference=Stop 时会被当作终止错误；构建与校验期间临时放宽。
            $oldEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                $gradleOptions = @()
                $apkOptions = @('--abi', $TargetAbi)
                if ($RequireMobi) {
                    $gradleOptions = @(New-QaMobiLibrary -Stage $destination -Abi $TargetAbi)
                    $apkOptions += '--require-mobi'
                }
                & .\gradlew.bat --no-daemon --stacktrace -PlocalReaderQa "-PtargetAbi=$TargetAbi" `
                    @gradleOptions :app:assembleDebug :app:assembleDebugAndroidTest `
                    --max-workers=2 --console=plain 2>&1 | ForEach-Object { Write-Output ([string]$_) }
                $gradleExit = $LASTEXITCODE
                if ($gradleExit -ne 0) {
                    throw "Gradle QA build failed with exit code $gradleExit. Staged source: $destination"
                }

                & python validation/check-rn-apk.py app/build/outputs/apk/debug @apkOptions 2>&1 | ForEach-Object { Write-Output ([string]$_) }
                $checkExit = $LASTEXITCODE
                if ($checkExit -ne 0) {
                    throw "QA APK validation failed. Staged source: $destination"
                }
            }
            finally {
                $ErrorActionPreference = $oldEap
            }

            Invoke-WorkspaceManifest 'artifacts'
            Write-Output "QA build and native-library validation passed (target ABI: $TargetAbi)."
            Write-Output "Staged source and APK outputs: $destination"
        }
        finally {
            Pop-Location
        }
    }
}
catch {
    if ($worktreeCreated) {
        Write-Output "QA build failed; worktree kept for diagnosis: $destination"
    }
    throw
}

if ($CleanupOnSuccess) {
    $resolved = (Resolve-Path -LiteralPath $destination).ProviderPath
    if ($resolved -ne "D:\qa\$runName" -or $runName -notmatch '^openleaf-ascii-qa-\d{8}-\d{6}-\d{3}$' -or
        ((Get-Item -LiteralPath $resolved -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "拒绝清理未核实的 QA 路径：$destination"
    }
    # 先摘掉 node_modules 联接，避免 git worktree remove 留下联接目录。
    $nmPath = Join-Path $destination 'node_modules'
    $nmItem = Get-Item -LiteralPath $nmPath -Force -ErrorAction SilentlyContinue
    if ($null -ne $nmItem -and ($nmItem.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        [IO.Directory]::Delete($nmPath, $false)
    }
    $removeResult = Invoke-Git @('-C', $source, 'worktree', 'remove', '--force', $destination)
    if ($removeResult.ExitCode -ne 0) {
        Write-Warning "Worktree cleanup failed; run 'git worktree prune' after removing $destination"
    }
    else {
        if (Test-Path -LiteralPath $destination) { Remove-PathSafely $destination }
        Write-Output "Worktree removed: $destination"
    }
}
