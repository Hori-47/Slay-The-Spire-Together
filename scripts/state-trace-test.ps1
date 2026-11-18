param([string]$SettingsFile = '', [string]$NetworkReport = '')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
if (!$NetworkReport) { $NetworkReport = Join-Path $repo 'dist/network-combat-test.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$network = Get-Content -LiteralPath $NetworkReport -Raw | ConvertFrom-Json
$hash = (Get-FileHash -LiteralPath (Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar')).Hash.ToLowerInvariant()
if ($network.status -ne 'passed' -or $network.artifactSha256 -cne $hash -or @($network.peerReports).Count -lt 2) { throw '需要同一制品的网络测试记录' }
foreach ($id in $network.peerReports) { if ($id -notmatch '^[a-f0-9]{32}$') { throw '非法运行编号' } }
$left = Join-Path $settings.workDir "isolated-combat-$($network.peerReports[0])/trace-states/000001.bin"
$right = Join-Path $settings.workDir "isolated-combat-$($network.peerReports[1])/trace-states/000001.bin"
foreach ($path in @($left,$right)) {
    if ((Get-FileHash -LiteralPath $path).Hash.ToLowerInvariant() -cne $network.completedHashes[0]) { throw '状态文件与网络摘要不符' }
}
$compare = Join-Path $PSScriptRoot 'compare-states.ps1'
$text = & $compare -SettingsFile $SettingsFile -Left $left -Right $right
$same = ($text -join "`n") | ConvertFrom-Json
if (!$same.same -or $same.differenceCount -ne 0) { throw '相同状态被误判' }
$testDir = Join-Path $settings.workDir ('trace-check-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $testDir | Out-Null
$bytes = [IO.File]::ReadAllBytes($left)
$bytes[$bytes.Length-1] = $bytes[$bytes.Length-1] -bxor 1
$changed = Join-Path $testDir 'changed-rng.bin'
[IO.File]::WriteAllBytes($changed,$bytes)
$text = & $compare -SettingsFile $SettingsFile -Left $left -Right $changed
$different = ($text -join "`n") | ConvertFrom-Json
if ($different.same -or $different.differenceCount -ne 1 -or $different.differences[0].field -ne 'rng/miscRng/state1') { throw '未定位到被改变的 RNG 字段' }
$truncated = Join-Path $testDir 'truncated.bin'
[IO.File]::WriteAllBytes($truncated,$bytes[0..($bytes.Length-2)])
$rejected = $false
try { & $compare -SettingsFile $SettingsFile -Left $truncated 2>$null | Out-Null } catch { $rejected = $true }
if (!$rejected) { throw '截断状态未被拒绝' }
@{status='passed';artifactSha256=$hash;sourceTrace=$left;testDirectory=$testDir;
    checks=@('identical real replica states','one changed RNG bit localized','truncated state rejected')} |
    ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $repo 'dist/state-trace-test.json') -Encoding utf8
Write-Host '状态差异工具：相同状态、RNG 单字段差异和截断拒绝均通过。'
