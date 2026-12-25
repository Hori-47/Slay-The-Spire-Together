param(
    [string]$SettingsFile = '',
    [string]$WorkDir = '',
    [string[]]$RunId = @(),
    [switch]$Apply
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
if (!$WorkDir) { $WorkDir = $settings.workDir }
if (![IO.Path]::IsPathRooted($WorkDir)) { $WorkDir = Join-Path $repo $WorkDir }
$workRoot = [IO.Path]::GetFullPath($WorkDir).TrimEnd('\','/')
$workPrefix = $workRoot + [IO.Path]::DirectorySeparatorChar
if (!(Test-Path -LiteralPath $workRoot -PathType Container) -or $workRoot -eq [IO.Path]::GetPathRoot($workRoot).TrimEnd('\','/')) {
    throw '必须指定已存在的测试工作目录，不能使用盘符根目录'
}

# Check every ancestor: GetFullPath alone does not resolve junctions or symbolic links.
function Assert-PlainPath([string]$Path) {
    $item = Get-Item -LiteralPath $Path -Force
    while ($null -ne $item) {
        if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { throw "拒绝经过链接或联接点的路径：$Path" }
        $item = if ($item -is [IO.DirectoryInfo]) { $item.Parent } else { $item.Directory }
    }
}
Assert-PlainPath $workRoot
foreach ($id in $RunId) { if ($id -cnotmatch '^[a-f0-9]{32}$') { throw 'RunId 格式非法' } }

$sourceFiles = [ordered]@{
    'desktop-1.0.jar' = (Join-Path $settings.gameDir 'desktop-1.0.jar')
    'ModTheSpire.jar' = $settings.modTheSpireJar
    'mods/BaseMod.jar' = $settings.baseModJar
}
$sourceJre = [IO.Path]::GetFullPath((Join-Path $settings.gameDir 'jre'))
Assert-PlainPath $sourceJre
foreach ($file in Get-ChildItem -LiteralPath $sourceJre -File -Recurse -Force) {
    Assert-PlainPath $file.FullName
    $relative = $file.FullName.Substring($sourceJre.Length).TrimStart('\','/')
    $sourceFiles[(Join-Path 'jre' $relative)] = $file.FullName
}
$sources = @{}
foreach ($relative in $sourceFiles.Keys) {
    $source = [IO.Path]::GetFullPath($sourceFiles[$relative])
    Assert-PlainPath $source
    if ($source.StartsWith($workPrefix, [StringComparison]::OrdinalIgnoreCase)) { throw '原始依赖不能位于待清理工作目录内' }
    $sources[$relative] = @{path=$source; hash=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash; length=(Get-Item -LiteralPath $source).Length}
}

function Test-Running([string]$Runtime, [int]$RecordedPid) {
    # PID reuse is deliberately treated as busy. Also detect a manually restarted runtime.
    if ($RecordedPid -gt 0 -and (Get-Process -Id $RecordedPid -ErrorAction SilentlyContinue)) { return $true }
    $prefix = $Runtime + [IO.Path]::DirectorySeparatorChar
    foreach ($process in Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'") {
        if (!$process.ExecutablePath) { throw '无法核实 Java 进程路径，停止清理' }
        if (([string]$process.ExecutablePath).StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase) -or ([string]$process.CommandLine).Contains($Runtime)) { return $true }
    }
    return $false
}

$runs = @()
$skipped = @()
$removedBytes = 0L
$planBytes = 0L
$failure = $null
try {
foreach ($directory in Get-ChildItem -LiteralPath $workRoot -Directory -Filter 'isolated-combat-*') {
    if ($directory.Name -cnotmatch '^isolated-combat-([a-f0-9]{32})$') { continue }
    $id = $Matches[1]
    if ($RunId.Count -gt 0 -and $RunId -cnotcontains $id) { continue }
    $runtime = [IO.Path]::GetFullPath($directory.FullName)
    if (!$runtime.StartsWith($workPrefix, [StringComparison]::OrdinalIgnoreCase)) { throw '测试目录越界' }
    try {
        Assert-PlainPath $runtime
        $marker = Join-Path $runtime 'harness-marker.txt'
        $reportPath = Join-Path $runtime "launcher-result-$id.json"
        Assert-PlainPath $marker
        Assert-PlainPath $reportPath
        if ((Get-Content -LiteralPath $marker -Raw).Trim() -cne $id) { throw '目录标记不匹配' }
        $report = Get-Content -LiteralPath $reportPath -Raw | ConvertFrom-Json
        if ($report.runId -cne $id -or $report.status -cne 'passed' -or !$report.launcher.resultIdentityValidated -or !$report.launcher.processStarted `
                -or $report.launcher.cleanupFailure -or !$report.launcher.finishedAtUtc `
                -or [IO.Path]::GetFullPath($report.launcher.isolatedRuntime) -ine $runtime) { throw '缺少对应目录的成功收尾报告' }
        if (Test-Running $runtime $report.launcher.processId) { throw '测试进程仍在运行或 PID 已被复用' }
    } catch { $skipped += @{runId=$id; reason=$_.Exception.Message}; continue }

    $files = @()
    foreach ($relative in $sourceFiles.Keys) {
        $target = [IO.Path]::GetFullPath((Join-Path $runtime $relative))
        if (!$target.StartsWith($runtime + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw '待清理文件越界' }
        if (!(Test-Path -LiteralPath $target -PathType Leaf)) { continue }
        Assert-PlainPath $target
        $source = $sources[$relative]
        $length = (Get-Item -LiteralPath $target).Length
        if ($length -ne $source.length -or (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -cne $source.hash) { continue }
        $files += [ordered]@{path=$target; bytes=$length; sha256=$source.hash.ToLowerInvariant(); removed=$false}
        $planBytes += $length
    }
    $runs += [ordered]@{runId=$id; files=$files}
    if ($Apply -and $files.Count -gt 0) {
        if (Test-Running $runtime $report.launcher.processId) { throw '清理前检测到测试进程启动' }
        foreach ($file in $files) {
            Assert-PlainPath $file.path
            if ((Get-FileHash -LiteralPath $file.path -Algorithm SHA256).Hash.ToLowerInvariant() -cne $file.sha256) { throw '清理前文件改变' }
            # Deliberately remove individual verified files only; preserve all directories and evidence.
            Remove-Item -LiteralPath $file.path -Force
            $file.removed = $true
            $removedBytes += $file.bytes
        }
    }
}
} catch { $failure = $_.Exception.Message }
$manifest = Join-Path $workRoot ("asset-cleanup-{0}.json" -f [Guid]::NewGuid().ToString('N'))
[ordered]@{applied=[bool]$Apply; workRoot=$workRoot; createdAtUtc=[DateTime]::UtcNow.ToString('o');
    reclaimableBytes=$planBytes; removedBytes=$removedBytes; runs=$runs; skipped=$skipped; failure=$failure;
    preserved='mod artifacts, markers, reports, recordings, trace states, screenshots, profiles and unknown/changed files'} |
    ConvertTo-Json -Depth 9 | Set-Content -LiteralPath $manifest -Encoding utf8
Write-Host ("已检查 {0} 个结束的测试；可清理 {1:N2} GiB，已清理 {2:N2} GiB。记录：{3}" -f $runs.Count, ($planBytes/1GB), ($removedBytes/1GB), $manifest)
if ($failure) { throw $failure }
