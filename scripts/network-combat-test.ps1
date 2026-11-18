param([string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
$hash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$run = Join-Path $settings.workDir "network-$session"
New-Item -ItemType Directory -Path $run | Out-Null
$portFile = Join-Path $run 'port.txt'
$stdout = Join-Path $run 'relay.stdout.log'
$stderr = Join-Path $run 'relay.stderr.log'
$java = Join-Path $settings.gameDir 'jre/bin/java.exe'
$relay = $null
$jobs = @()
$passed = $false
$failure = $null
$reports = @()
try {
    $arguments = @('-cp', ('"' + $artifact + '"'), 'io.spirecoop.transport.CombatRelay',
        ('"' + $portFile + '"'), $session, $token, $hash)
    $relay = Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $run `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $deadline = [DateTime]::UtcNow.AddSeconds(10)
    while (!(Test-Path -LiteralPath $portFile)) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $deadline) { throw '协调进程未启动' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw)
    foreach ($player in @('A', 'B')) {
        $jobs += Start-Job -ScriptBlock {
            param($script, $config, $port, $player, $session, $token)
            & $script -SettingsFile $config -TimeoutSeconds 180 -NetworkPort $port -NetworkPlayer $player `
                -NetworkSession $session -NetworkToken $token -FastMode:($player -eq 'B')
        } -ArgumentList (Join-Path $PSScriptRoot 'combat-test.ps1'), $SettingsFile, $port, $player, $session, $token
    }
    # Each child script owns and closes its exact game PID, including failure paths.
    $jobs | Wait-Job -Timeout 240 | Out-Null
    foreach ($job in $jobs) {
        if ($job.State -ne 'Completed') { throw "游戏测试子任务失败：$($job.State)" }
        Receive-Job -Job $job -ErrorAction Stop
    }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw '协调进程未完成双端确认' }
    foreach ($player in @('A', 'B')) {
        $report = Get-Content -LiteralPath (Join-Path $repo "dist/combat-network-$player.json") -Raw | ConvertFrom-Json
        if ($report.status -ne 'passed' -or !$report.networkedCombat -or $report.committedSequence -ne 9 `
                -or $report.artifactSha256 -cne $hash -or $report.networkPlayer -cne $player `
                -or $report.networkSession -cne $session) { throw '双端报告身份或完成状态不匹配' }
        $reports += $report
    }
    if ($reports[0].launcher.processId -eq $reports[1].launcher.processId `
            -or $reports[0].launcher.isolatedRuntime -eq $reports[1].launcher.isolatedRuntime `
            -or @($reports[0].completedHashes).Count -ne 9 `
            -or ($reports[0].completedHashes -join ',') -cne ($reports[1].completedHashes -join ',')) {
        throw '两端不是独立进程，或逐动作校验和不一致'
    }
    $passed = $true
} catch { $failure = $_.Exception.Message }
finally {
    foreach ($job in $jobs) { if ($job.State -eq 'Running') { Stop-Job -Job $job }; Remove-Job -Job $job -Force }
    if ($relay -and !$relay.HasExited) { Stop-Process -Id $relay.Id; $relay.WaitForExit(5000) | Out-Null }
}
$summary = [ordered]@{
    status = if ($passed) { 'passed' } else { 'failed' }
    session = $session; artifactSha256 = $hash; scope = 'two-process-controlled-vanilla-card-chain'
    failure = $failure; peerReports = @($reports | ForEach-Object { $_.runId })
    completedHashes = if ($reports.Count -gt 0) { $reports[0].completedHashes } else { @() }
    relayStdout = $stdout; relayStderr = $stderr
    replayFile = (Join-Path $run 'replay.frames')
    replaySha256 = if ($passed) { (Get-FileHash -LiteralPath (Join-Path $run 'replay.frames') -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
    publicLobbyImplemented = $false; enemyTurnImplemented = $true
}
$destination = Join-Path $repo 'dist/network-combat-test.json'
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $destination -Encoding utf8
if (!$passed) { throw "双进程原版卡牌测试失败：$failure；报告：$destination" }
Write-Host "双游戏进程 TCP 原版卡牌测试通过：$destination"
