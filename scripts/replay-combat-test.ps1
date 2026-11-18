param([string]$SettingsFile = '', [switch]$Sandbox, [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory')][string]$Fixture = 'basic')
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$recordName = if ($Sandbox) { 'dist/network-sandbox-test.json' } else { 'dist/network-combat-test.json' }
if ($Fixture -ne 'basic') { $recordName = $recordName.Replace('.json', "-$Fixture.json") }
$record = Get-Content -LiteralPath (Join-Path $repo $recordName) -Raw | ConvertFrom-Json
$hash = (Get-FileHash -LiteralPath (Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar') -Algorithm SHA256).Hash.ToLowerInvariant()
if ($record.status -ne 'passed' -or $hash -cne $record.artifactSha256 `
        -or (Get-FileHash -LiteralPath $record.replayFile -Algorithm SHA256).Hash.ToLowerInvariant() -cne $record.replaySha256) {
    throw '回放需要当前同一制品的完整网络测试记录，且记录哈希必须一致'
}
& (Join-Path $PSScriptRoot 'combat-test.ps1') -SettingsFile $SettingsFile -FastMode `
    -ReplayFile $record.replayFile -NetworkSession $record.session -NetworkContentHash $record.runtimeSha256 -SandboxReplay:$Sandbox -TimeoutSeconds 180 -Fixture $Fixture
$replayReport = if ($Sandbox) { 'dist/combat-replay-sandbox.json' } elseif ($Fixture -eq 'basic') { 'dist/combat-replay.json' } else { "dist/combat-replay-$Fixture.json" }
if ($Sandbox -and $Fixture -ne 'basic') { $replayReport = $replayReport.Replace('.json', "-$Fixture.json") }
$replayed = Get-Content -LiteralPath (Join-Path $repo $replayReport) -Raw | ConvertFrom-Json
if ($replayed.status -ne 'passed' -or ($record.completedHashes -join ',') -cne ($replayed.completedHashes -join ',')) {
    throw '网络记录离线回放不一致'
}
Write-Host "网络记录已在独立游戏进程中回放两次，$(@($record.completedHashes).Count) 个动作完成点全部一致。"
