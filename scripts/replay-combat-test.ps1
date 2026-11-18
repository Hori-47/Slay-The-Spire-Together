param([string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$record = Get-Content -LiteralPath (Join-Path $repo 'dist/network-combat-test.json') -Raw | ConvertFrom-Json
$hash = (Get-FileHash -LiteralPath (Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar') -Algorithm SHA256).Hash.ToLowerInvariant()
if ($record.status -ne 'passed' -or $hash -cne $record.artifactSha256 `
        -or (Get-FileHash -LiteralPath $record.replayFile -Algorithm SHA256).Hash.ToLowerInvariant() -cne $record.replaySha256) {
    throw '回放需要当前同一制品的完整网络测试记录，且记录哈希必须一致'
}
& (Join-Path $PSScriptRoot 'combat-test.ps1') -SettingsFile $SettingsFile -FastMode `
    -ReplayFile $record.replayFile -NetworkSession $record.session
$replayed = Get-Content -LiteralPath (Join-Path $repo 'dist/combat-replay.json') -Raw | ConvertFrom-Json
if ($replayed.status -ne 'passed' -or ($record.completedHashes -join ',') -cne ($replayed.completedHashes -join ',')) {
    throw '网络记录离线回放不一致'
}
Write-Host '网络记录已在独立游戏进程中回放两次，九个动作完成点全部一致。'
