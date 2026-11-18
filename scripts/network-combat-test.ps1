param([string]$SettingsFile = '', [switch]$SandboxAuto, [switch]$Interactive, [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory')][string]$Fixture = 'basic')
$ErrorActionPreference = 'Stop'
if ($Interactive -and $Fixture -ne 'basic') { throw '扩展内容场景尚未开放手动入口' }
if ($SandboxAuto -and $Fixture -notin @('basic','starter')) { throw '完整自动战斗仅支持 basic 和 starter 场景' }
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
$hash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
. (Join-Path $PSScriptRoot 'runtime-fingerprint.ps1')
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar (Join-Path $settings.gameDir 'desktop-1.0.jar') `
    -BaseModJar $settings.baseModJar -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture $Fixture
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
$players = switch ($Fixture) { 'party3' { @('A','B','C') }; 'party4' { @('A','B','C','D') }; 'party4choice' { @('A','B','C','D') }; default { @('A','B') } }
try {
    $arguments = @('-cp', ('"' + $artifact + '"'), 'io.spirecoop.transport.CombatRelay',
        ('"' + $portFile + '"'), $session, $token, $runtimeHash)
    $arguments += $(if ($SandboxAuto -or $Interactive) { 'sandbox' } else { 'fixed' })
    $arguments += ($players -join ',')
    $relay = Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $run `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $deadline = [DateTime]::UtcNow.AddSeconds(10)
    while (!(Test-Path -LiteralPath $portFile)) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $deadline) { throw '协调进程未启动' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw)
    foreach ($player in $players) {
        $jobs += Start-Job -ScriptBlock {
            param($script, $config, $port, $player, $session, $token, $runtimeHash, $sandbox, $interactive, $fixture)
            $timeout = if ($interactive) { 1800 } else { 180 }
            & $script -SettingsFile $config -TimeoutSeconds $timeout -NetworkPort $port -NetworkPlayer $player `
                -NetworkSession $session -NetworkToken $token -NetworkContentHash $runtimeHash -FastMode:($player -ne 'A') `
                -SandboxAuto:$sandbox -Interactive:$interactive -Fixture $fixture
        } -ArgumentList (Join-Path $PSScriptRoot 'combat-test.ps1'), $SettingsFile, $port, $player, $session, $token, $runtimeHash, $SandboxAuto.IsPresent, $Interactive.IsPresent, $Fixture
    }
    # Each child script owns and closes its exact game PID, including failure paths.
    $waitSeconds = if ($Interactive) { 1860 } else { 240 }
    $jobs | Wait-Job -Timeout $waitSeconds | Out-Null
    foreach ($job in $jobs) {
        # Surface the child's actual exception and report path before the generic job-state fallback.
        Receive-Job -Job $job -ErrorAction Stop
        if ($job.State -ne 'Completed') { throw "游戏测试子任务失败：$($job.State)" }
    }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw '协调进程未完成全员确认' }
    foreach ($player in $players) {
        $reportFile = if ($SandboxAuto -or $Interactive) { "dist/sandbox-$player.json" } else { "dist/combat-network-$player.json" }
        if ($Interactive) { $reportFile = "dist/manual-sandbox-$player.json" }
        if ($Fixture -ne 'basic') { $reportFile = $reportFile.Replace('.json', "-$Fixture.json") }
        $report = Get-Content -LiteralPath (Join-Path $repo $reportFile) -Raw | ConvertFrom-Json
        if ($report.status -ne 'passed' -or !$report.networkedCombat -or $report.committedSequence -lt 1 `
                -or $report.artifactSha256 -cne $hash -or $report.networkPlayer -cne $player `
                -or $report.networkSession -cne $session -or $report.runtimeSha256 -cne $runtimeHash -or $report.fixture -cne $Fixture) { throw '参与端报告身份或完成状态不匹配' }
        $reports += $report
        if ($SandboxAuto -or $Interactive) {
            if (!$report.battleWon -or $report.enemyHealth -ne 0) { throw '沙盒未取得胜利' }
        } elseif ($report.committedSequence -ne 9 -or $report.playerCount -ne $players.Count) { throw '固定测试动作数不匹配' }
    }
    if (@($reports.launcher.processId | Select-Object -Unique).Count -ne $players.Count `
            -or @($reports.launcher.isolatedRuntime | Select-Object -Unique).Count -ne $players.Count) { throw '测试端不是独立进程和目录' }
    foreach ($report in $reports) {
        if (@($report.completedHashes).Count -ne $report.committedSequence `
                -or ($reports[0].completedHashes -join ',') -cne ($report.completedHashes -join ',')) {
            throw '参与者的逐动作校验和不一致'
        }
    }
    $passed = $true
} catch { $failure = $_.Exception.Message }
finally {
    foreach ($job in $jobs) { if ($job.State -eq 'Running') { Stop-Job -Job $job }; Remove-Job -Job $job -Force }
    if ($relay -and !$relay.HasExited) { Stop-Process -Id $relay.Id; $relay.WaitForExit(5000) | Out-Null }
}
$summary = [ordered]@{
    status = if ($passed) { 'passed' } else { 'failed' }
    session = $session; artifactSha256 = $hash; scope = 'network-controlled-vanilla-card-chain'
    runtimeSha256 = $runtimeHash; fixture = $Fixture; playerCount = $players.Count
    failure = $failure; peerReports = @($reports | ForEach-Object { $_.runId })
    completedHashes = if ($reports.Count -gt 0) { $reports[0].completedHashes } else { @() }
    relayStdout = $stdout; relayStderr = $stderr
    replayFile = (Join-Path $run 'replay.frames')
    replaySha256 = if ($passed) { (Get-FileHash -LiteralPath (Join-Path $run 'replay.frames') -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
    publicLobbyImplemented = $false; enemyTurnImplemented = $true
}
$destination = Join-Path $repo $(if ($SandboxAuto -or $Interactive) { 'dist/network-sandbox-test.json' } else { 'dist/network-combat-test.json' })
if ($Interactive) { $destination = Join-Path $repo 'dist/manual-network-sandbox-test.json' }
if ($Fixture -ne 'basic') { $destination = $destination.Replace('.json', "-$Fixture.json") }
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $destination -Encoding utf8
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $run 'network-result.json') -Encoding utf8
if (!$passed) { throw "多进程原版卡牌测试失败：$failure；报告：$destination" }
Write-Host "$($players.Count) 个独立游戏进程 TCP 原版卡牌测试通过：$destination"
