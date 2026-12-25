param(
    [string]$SettingsFile = '',
    [ValidateSet('concurrent-choice', 'dual-choice', 'suspend-kill', 'party4-all-classes', 'multi-combat', 'general-combat', 'choice-screens', 'vanilla-bosses', 'vanilla-splits-rebirth', 'vanilla-act4-heart')][string]$Fixture = 'concurrent-choice',
    [ValidateRange(30, 600)][int]$TimeoutSeconds = 180
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
if (!(Test-Path -LiteralPath $artifact -PathType Leaf)) { throw 'Missing artifact dist/SpireCoop-0.1.0-dev.jar; run build.ps1 first.' }

$gameJar = Join-Path $settings.gameDir 'desktop-1.0.jar'
$gameJre = Join-Path $settings.gameDir 'jre'
$javaExe = Join-Path $gameJre 'bin/java.exe'
foreach ($req in @($gameJar, $javaExe, $settings.modTheSpireJar, $settings.baseModJar)) {
    if (!(Test-Path -LiteralPath $req -PathType Leaf)) { throw "Missing dependency: $req" }
}

$workRoot = if ($settings.PSObject.Properties.Name -contains 'workDir') { [string]$settings.workDir } else { Join-Path $repo 'work' }
if (![IO.Path]::IsPathRooted($workRoot)) { $workRoot = Join-Path $repo $workRoot }
$workRoot = [IO.Path]::GetFullPath($workRoot)

$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$fpCode = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'runtime-fingerprint.ps1'), [Text.Encoding]::UTF8)
. ([scriptblock]::Create($fpCode))
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar $gameJar -BaseModJar $settings.baseModJar `
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture $Fixture

$players = if ($Fixture -eq 'party4-all-classes') { @('A', 'B', 'C', 'D') } elseif ($Fixture -eq 'choice-screens') { @('A', 'B', 'C') } else { @('A', 'B') }
$rosterArg = $players -join ','
$isMultiCombat = ($Fixture -eq 'multi-combat')

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$runDir = Join-Path $workRoot "multiqueue-$Fixture-$session"
New-Item -ItemType Directory -Path $runDir | Out-Null

function Start-RelayInstance([string]$SubDir, [long]$CombatId) {
    $dir = Join-Path $runDir $SubDir
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
    $portFile = Join-Path $dir 'port.txt'
    $outLog = Join-Path $dir 'relay.stdout.log'
    $errLog = Join-Path $dir 'relay.stderr.log'
    $replayFrames = Join-Path $dir 'scheduler-replay.frames'
    $relayArgs = @('-cp', ('"' + $artifact + '"'), 'io.spirecoop.transport.SchedulerRelay',
        ('"' + $portFile + '"'), $session, $token, $runtimeHash, "$CombatId", $rosterArg)
    $proc = Start-Process -FilePath $javaExe -ArgumentList $relayArgs -WorkingDirectory $dir `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $outLog -RedirectStandardError $errLog
    $null = $proc.Handle
    $portDeadline = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($proc.HasExited -or [DateTime]::UtcNow -ge $portDeadline) {
            throw "SchedulerRelay ($SubDir) failed to start"
        }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    return @{ proc = $proc; port = $port; stdout = $outLog; stderr = $errLog; replay = $replayFrames }
}

function Start-IsolatedGame {
    param(
        [string]$Label,
        [string]$Player,
        [int]$Port,
        [int]$Port2,
        [bool]$FastMode,
        [string]$ReplayPath,
        [string]$ReplayPath2
    )
    $runId = [Guid]::NewGuid().ToString('N')
    $runtime = Join-Path $workRoot "isolated-combat-$runId"
    New-Item -ItemType Directory -Path $runtime | Out-Null
    foreach ($sub in @('mods', 'user', 'logs', 'appdata/local', 'appdata/roaming', 'temp')) {
        New-Item -ItemType Directory -Path (Join-Path $runtime $sub) | Out-Null
    }
    Copy-Item -LiteralPath $gameJar -Destination (Join-Path $runtime 'desktop-1.0.jar')
    Copy-Item -LiteralPath $gameJre -Destination (Join-Path $runtime 'jre') -Recurse
    Copy-Item -LiteralPath $settings.modTheSpireJar -Destination (Join-Path $runtime 'ModTheSpire.jar')
    Copy-Item -LiteralPath $settings.baseModJar -Destination (Join-Path $runtime 'mods/BaseMod.jar')
    Copy-Item -LiteralPath $artifact -Destination (Join-Path $runtime 'mods/SpireCoop.jar')
    [IO.File]::WriteAllText((Join-Path $runtime 'harness-marker.txt'), $runId, [Text.UTF8Encoding]::new($false))

    $argsList = @(
        '-Xmx1024m',
        ('-Duser.home="' + (Join-Path $runtime 'user') + '"'),
        ('-Djava.io.tmpdir="' + (Join-Path $runtime 'temp') + '"'),
        ('-Dspirecoop.logs="' + (Join-Path $runtime 'logs') + '"'),
        '-Dspirecoop.harness=multi-queue-v1',
        ('-Dspirecoop.mqFixture=' + $Fixture),
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $session)
    )
    if ($ReplayPath) {
        $argsList += ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
        if ($ReplayPath2) { $argsList += ('-Dspirecoop.replayFile2="' + $ReplayPath2 + '"') }
    } else {
        $argsList += @(
            ('-Dspirecoop.networkPlayer=' + $Player),
            ('-Dspirecoop.networkPort=' + $Port),
            ('-Dspirecoop.networkToken=' + $token),
            '-Dspirecoop.remoteHost=127.0.0.1'
        )
        if ($Port2 -gt 0) { $argsList += ('-Dspirecoop.networkPort2=' + $Port2) }
    }
    $argsList += @('-jar', 'ModTheSpire.jar', '--skip-launcher', '--skip-intro', '--mods', 'basemod,spirecoop')

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = Join-Path $runtime 'jre/bin/java.exe'
    $psi.Arguments = ($argsList -join ' ')
    $psi.WorkingDirectory = $runtime
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.EnvironmentVariables['USERPROFILE'] = (Join-Path $runtime 'user')
    $psi.EnvironmentVariables['LOCALAPPDATA'] = (Join-Path $runtime 'appdata/local')
    $psi.EnvironmentVariables['APPDATA'] = (Join-Path $runtime 'appdata/roaming')
    $psi.EnvironmentVariables['TEMP'] = (Join-Path $runtime 'temp')
    $psi.EnvironmentVariables['TMP'] = (Join-Path $runtime 'temp')

    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    $stdoutFile = Join-Path $runtime "game-$runId.stdout.log"
    $stderrFile = Join-Path $runtime "game-$runId.stderr.log"
    $null = $proc.Start()
    $outTask = $proc.StandardOutput.ReadToEndAsync()
    $errTask = $proc.StandardError.ReadToEndAsync()

    return @{
        label = $Label
        player = $Player
        runId = $runId
        runtime = $runtime
        resultPath = (Join-Path $runtime "result-$runId.json")
        stdoutFile = $stdoutFile
        stderrFile = $stderrFile
        process = $proc
        outTask = $outTask
        errTask = $errTask
    }
}

function Stop-IsolatedGame($handle) {
    if ($null -eq $handle) { return }
    try {
        if (!$handle.process.HasExited) {
            $handle.process.Kill()
            $null = $handle.process.WaitForExit(5000)
        }
    } catch { }
    try {
        if ($handle.outTask.Wait(2000)) { [IO.File]::WriteAllText($handle.stdoutFile, $handle.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($handle.errTask.Wait(2000)) { [IO.File]::WriteAllText($handle.stderrFile, $handle.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

$relay1 = $null
$relay2 = $null
$games = @()
$replayGame = $null
$passed = $false
$failure = $null
$peerResults = @()
$resultReplay = $null

try {
    $relay1 = Start-RelayInstance -SubDir 'combat1' -CombatId 1
    $port2 = 0
    if ($isMultiCombat) {
        $relay2 = Start-RelayInstance -SubDir 'combat2' -CombatId 2
        $port2 = $relay2.port
        Write-Host "SchedulerRelays listening on 127.0.0.1:$($relay1.port) and :$port2 (fixture=$Fixture, players=$rosterArg)"
    } else {
        Write-Host "SchedulerRelay listening on 127.0.0.1:$($relay1.port) (fixture=$Fixture, players=$rosterArg)"
    }

    for ($i = 0; $i -lt $players.Count; $i++) {
        $p = $players[$i]
        if ($i -gt 0) { Start-Sleep -Seconds 2 }
        $games += Start-IsolatedGame -Label $p -Player $p -Port $relay1.port -Port2 $port2 -FastMode ($p -ne 'A') -ReplayPath '' -ReplayPath2 ''
    }

    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        $allDone = $true
        foreach ($g in $games) {
            if (!(Test-Path -LiteralPath $g.resultPath -PathType Leaf)) {
                $allDone = $false
                if ($g.process.HasExited) {
                    throw "Game $($g.player) exited prematurely with code $($g.process.ExitCode)"
                }
            }
        }
        if ($allDone) { break }
        Start-Sleep -Milliseconds 250
    }
    foreach ($g in $games) {
        if (!(Test-Path -LiteralPath $g.resultPath -PathType Leaf)) {
            throw "Timed out waiting for Game $($g.player) result"
        }
        Stop-IsolatedGame $g
    }

    if (!$relay1.proc.WaitForExit(10000) -or $relay1.proc.ExitCode -ne 0) {
        throw "SchedulerRelay #1 did not exit cleanly (exitCode=$($relay1.proc.ExitCode))"
    }
    if ($relay2 -and (!$relay2.proc.WaitForExit(10000) -or $relay2.proc.ExitCode -ne 0)) {
        throw "SchedulerRelay #2 did not exit cleanly (exitCode=$($relay2.proc.ExitCode))"
    }

    foreach ($g in $games) {
        $res = Get-Content -LiteralPath $g.resultPath -Raw | ConvertFrom-Json
        if ($res.status -ne 'passed') { throw "Game $($g.player) failed: $($res.failure)" }
        $peerResults += $res
    }
    $refHashes = ($peerResults[0].completedHashes -join ',')
    foreach ($res in $peerResults) {
        if (($res.completedHashes -join ',') -cne $refHashes) {
            throw "Peer $($res.networkPlayer) boundary SHA-256 hashes diverged from peer A"
        }
        if ($isMultiCombat -and !$res.staleGenerationRejected) {
            throw "Peer $($res.networkPlayer) did not verify stale combat generation rejection"
        }
    }
    Write-Host "Multi-process TCP combat passed for $($players.Count) peers ($rosterArg): $(@($peerResults[0].completedHashes).Count) matching boundaries"

    # Offline replay twice in an independent isolated game process.
    $rp2 = if ($relay2) { $relay2.replay } else { '' }
    $replayGame = Start-IsolatedGame -Label 'replay' -Player '' -Port 0 -Port2 0 -FastMode $true -ReplayPath $relay1.replay -ReplayPath2 $rp2
    $replayDeadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $replayDeadline) {
        if (Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf) { break }
        if ($replayGame.process.HasExited -and !(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) {
            throw "Replay game exited prematurely with code $($replayGame.process.ExitCode)"
        }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) {
        throw "Timed out waiting for offline replay result"
    }
    Stop-IsolatedGame $replayGame

    $resultReplay = Get-Content -LiteralPath $replayGame.resultPath -Raw | ConvertFrom-Json
    if ($resultReplay.status -ne 'passed') { throw "Offline replay failed: $($resultReplay.failure)" }
    if (($resultReplay.completedHashes -join ',') -cne $refHashes) {
        throw "Offline replay boundary hashes diverged from TCP session"
    }
    Write-Host "Offline replay passed twice in independent isolated game process!"
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    foreach ($g in $games) { Stop-IsolatedGame $g }
    Stop-IsolatedGame $replayGame
    foreach ($r in @($relay1, $relay2)) {
        if ($r -and $r.proc -and !$r.proc.HasExited) {
            try { Stop-Process -Id $r.proc.Id -Force; $null = $r.proc.WaitForExit(5000) } catch { }
        }
    }
}

$summary = [ordered]@{
    status = if ($passed) { 'passed' } else { 'failed' }
    scope = 'multi-queue-resumable-vanilla-combat'
    fixture = $Fixture
    playerCount = $players.Count
    players = $players
    session = $session
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    failure = $failure
    peerPids = @($games | ForEach-Object { $_.process.Id })
    peerRuntimes = @($games | ForEach-Object { $_.runtime })
    replayPid = if ($replayGame) { $replayGame.process.Id } else { $null }
    replayRuntime = if ($replayGame) { $replayGame.runtime } else { $null }
    staleGenerationRejected = if ($peerResults.Count -gt 0) { [bool]$peerResults[0].staleGenerationRejected } else { $false }
    committedHashes = if ($peerResults.Count -gt 0) { $peerResults[0].completedHashes } else { @() }
    peerAChecks = if ($peerResults.Count -gt 0) { $peerResults[0].checks } else { @() }
    replayChecks = if ($resultReplay) { $resultReplay.checks } else { @() }
    relay1Stdout = if ($relay1) { $relay1.stdout } else { $null }
    relay1Stderr = if ($relay1) { $relay1.stderr } else { $null }
    replayFile1 = if ($relay1) { $relay1.replay } else { $null }
    replaySha256_1 = if ($passed -and $relay1 -and (Test-Path -LiteralPath $relay1.replay)) { (Get-FileHash -LiteralPath $relay1.replay -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
    replayFile2 = if ($relay2) { $relay2.replay } else { $null }
    replaySha256_2 = if ($passed -and $relay2 -and (Test-Path -LiteralPath $relay2.replay)) { (Get-FileHash -LiteralPath $relay2.replay -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
}
$dest = Join-Path $repo "dist/multi-queue-combat-$Fixture.json"
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $dest -Encoding utf8
if (!$passed) {
    throw "Multi-queue combat test ($Fixture) FAILED: $failure (report: $dest)"
}
Write-Host "Multi-queue real-game TCP + 2x offline replay PASSED ($Fixture): $dest"
