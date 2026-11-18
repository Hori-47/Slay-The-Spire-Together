param([string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$testRoot = Join-Path $settings.workDir ('asset-cleanup-selftest-' + [Guid]::NewGuid().ToString('N'))
$sourceRoot = Join-Path $testRoot 'originals'
$runsRoot = Join-Path $testRoot 'runs'
New-Item -ItemType Directory -Path (Join-Path $sourceRoot 'jre/bin'), $runsRoot -Force | Out-Null
foreach ($name in @('desktop-1.0.jar','ModTheSpire.jar','BaseMod.jar','jre/bin/java.exe')) {
    Set-Content -LiteralPath (Join-Path $sourceRoot $name) -Value "Synthetic test bytes: $name" -NoNewline
}
$config = Join-Path $testRoot 'settings.json'
@{gameDir=$sourceRoot; modTheSpireJar=(Join-Path $sourceRoot 'ModTheSpire.jar'); baseModJar=(Join-Path $sourceRoot 'BaseMod.jar'); workDir=$runsRoot} |
    ConvertTo-Json | Set-Content -LiteralPath $config
$ids = @(1..5 | ForEach-Object { '{0:D32}' -f $_ })
foreach ($id in $ids) {
    $runtime = Join-Path $runsRoot "isolated-combat-$id"
    New-Item -ItemType Directory -Path (Join-Path $runtime 'mods'), (Join-Path $runtime 'jre/bin'), (Join-Path $runtime 'trace-states') -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'desktop-1.0.jar'), (Join-Path $sourceRoot 'ModTheSpire.jar') -Destination $runtime
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'BaseMod.jar') -Destination (Join-Path $runtime 'mods/BaseMod.jar')
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'jre/bin/java.exe') -Destination (Join-Path $runtime 'jre/bin/java.exe')
    Set-Content -LiteralPath (Join-Path $runtime 'harness-marker.txt') -Value $id -NoNewline
    foreach ($name in @('mods/SpireCoop.jar','trace-states/000001.bin','game.log','unknown.dat')) {
        Set-Content -LiteralPath (Join-Path $runtime $name) -Value 'Preserve this evidence' -NoNewline
    }
    @{runId=$id; status='passed'; launcher=@{resultIdentityValidated=$true; processStarted=$true; cleanupFailure=$null;
        processId=$(if ($id -eq $ids[2]) { $PID } else { 0 }); finishedAtUtc=[DateTime]::UtcNow.ToString('o');
        isolatedRuntime=$(if ($id -eq $ids[3]) { $sourceRoot } else { $runtime })}} |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runtime "launcher-result-$id.json")
}
Set-Content -LiteralPath (Join-Path $runsRoot "isolated-combat-$($ids[0])/mods/BaseMod.jar") -Value 'Changed; must retain' -NoNewline
Set-Content -LiteralPath (Join-Path $runsRoot "isolated-combat-$($ids[1])/harness-marker.txt") -Value 'wrong marker' -NoNewline
$linkRoot = Join-Path $testRoot 'linked-assets'
New-Item -ItemType Directory -Path $linkRoot | Out-Null
Copy-Item -LiteralPath (Join-Path $sourceRoot 'BaseMod.jar') -Destination $linkRoot
$link = Join-Path $runsRoot "isolated-combat-$($ids[4])/linked"
New-Item -ItemType Junction -Path $link -Target $linkRoot | Out-Null
# A junction in a runtime path must be rejected, even if its report and marker look valid.
$linkedWork = Join-Path $testRoot 'linked-work'
New-Item -ItemType Junction -Path $linkedWork -Target $runsRoot | Out-Null
$before = @{}
foreach ($file in Get-ChildItem -LiteralPath $sourceRoot -File -Recurse) { $before[$file.FullName] = (Get-FileHash -LiteralPath $file.FullName).Hash }
& (Join-Path $PSScriptRoot 'prune-test-assets.ps1') -SettingsFile $config
$firstGame = Join-Path $runsRoot "isolated-combat-$($ids[0])/desktop-1.0.jar"
if (!(Test-Path -LiteralPath $firstGame)) { throw '默认预览删除了文件' }
& (Join-Path $PSScriptRoot 'prune-test-assets.ps1') -SettingsFile $config -Apply
if (Test-Path -LiteralPath $firstGame) { throw '未清理匹配的依赖副本' }
foreach ($index in @(1,2,3)) {
    if (!(Test-Path -LiteralPath (Join-Path $runsRoot "isolated-combat-$($ids[$index])/desktop-1.0.jar"))) { throw '错误标记、活动 PID 或目录不匹配时删除了文件' }
}
foreach ($name in @('mods/BaseMod.jar','mods/SpireCoop.jar','trace-states/000001.bin','game.log','unknown.dat')) {
    if (!(Test-Path -LiteralPath (Join-Path $runsRoot "isolated-combat-$($ids[0])/$name"))) { throw "未保留证据或已修改文件：$name" }
}
foreach ($path in $before.Keys) { if ((Get-FileHash -LiteralPath $path).Hash -cne $before[$path]) { throw '原始文件改变' } }
if (!(Test-Path -LiteralPath (Join-Path $linkRoot 'BaseMod.jar'))) { throw '清理触及链接目标' }
$rejected = $false
try { & (Join-Path $PSScriptRoot 'prune-test-assets.ps1') -SettingsFile $config -WorkDir $linkedWork -Apply } catch { $rejected = $true }
if (!$rejected) { throw '未拒绝联接点工作目录' }
& (Join-Path $PSScriptRoot 'prune-test-assets.ps1') -SettingsFile $config -Apply
@{status='passed'; testRoot=$testRoot; checks=@('dry run','matching files only','modified files retained','evidence retained','marker guard','active PID guard','report path guard','junction guard','originals unchanged','idempotent')} |
    ConvertTo-Json | Set-Content -LiteralPath (Join-Path $repo 'dist/prune-test-assets-test.json')
Write-Host '测试资产清理工具的路径、进程和证据保护检查通过。'
