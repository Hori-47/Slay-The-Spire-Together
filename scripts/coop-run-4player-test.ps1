param(
    [string]$SettingsFile = '',
    [long]$Seed = 20261226,
    [ValidateRange(60, 600)][int]$TimeoutSeconds = 300
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
if (!(Test-Path -LiteralPath $artifact -PathType Leaf)) { throw 'Missing dist/SpireCoop-0.1.0-dev.jar; run build.ps1 first.' }

$gameJar = Join-Path $settings.gameDir 'desktop-1.0.jar'
$gameJre = Join-Path $settings.gameDir 'jre'
$javaExe = Join-Path $gameJre 'bin/java.exe'
$workRoot = [IO.Path]::GetFullPath([string]$settings.workDir)

$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$fpCode = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'runtime-fingerprint.ps1'), [Text.Encoding]::UTF8)
. ([scriptblock]::Create($fpCode))
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar $gameJar -BaseModJar $settings.baseModJar `
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture 'coop-run'

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$suiteDir = Join-Path $workRoot "coop-4player-$session"
New-Item -ItemType Directory -Path $suiteDir | Out-Null
$portFile = Join-Path $suiteDir 'port.txt'
$relayOut = Join-Path $suiteDir 'relay.stdout.log'
$relayErr = Join-Path $suiteDir 'relay.stderr.log'
$replayFrames = Join-Path $suiteDir 'run-replay.frames'
$players = @('A', 'B', 'C', 'D')

function Start-Peer4 {
    param([string]$Player, [int]$Port, [bool]$FastMode, [string]$RunMode, [string]$ReplayPath)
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
        '-Xmx896m',
        ('-Duser.home="' + (Join-Path $runtime 'user') + '"'),
        ('-Djava.io.tmpdir="' + (Join-Path $runtime 'temp') + '"'),
        ('-Dspirecoop.logs="' + (Join-Path $runtime 'logs') + '"'),
        ('-Dspirecoop.coopRun=' + $RunMode),
        '-Dspirecoop.roster=A,B,C,D',
        '-Dspirecoop.targetActs=1',
        '-Dspirecoop.autoBranch=vote4',
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $session)
    )
    if ($ReplayPath) {
        $argsList += ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
    } else {
        $argsList += @(
            ('-Dspirecoop.networkPlayer=' + $Player),
            ('-Dspirecoop.networkPort=' + $Port),
            ('-Dspirecoop.networkToken=' + $token),
            '-Dspirecoop.remoteHost=127.0.0.1'
        )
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
    $null = $proc.Start()
    return @{
        player = $Player; runId = $runId; runtime = $runtime
        resultPath = (Join-Path $runtime "result-$runId.json")
        stdoutFile = (Join-Path $runtime "game-$runId.stdout.log")
        stderrFile = (Join-Path $runtime "game-$runId.stderr.log")
        process = $proc
        outTask = $proc.StandardOutput.ReadToEndAsync()
        errTask = $proc.StandardError.ReadToEndAsync()
    }
}

function Stop-Peer4($h) {
    if ($null -eq $h) { return }
    try { if (!$h.process.HasExited) { $h.process.Kill(); $null = $h.process.WaitForExit(5000) } } catch { }
    try {
        if ($h.outTask.Wait(2000)) { [IO.File]::WriteAllText($h.stdoutFile, $h.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($h.errTask.Wait(2000)) { [IO.File]::WriteAllText($h.stderrFile, $h.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

$relay = Start-Process -FilePath $javaExe -ArgumentList @(
    '-Dspirecoop.targetActs=1',
    '-cp', ('"' + $artifact + '"'),
    'io.spirecoop.transport.RunRelay',
    ('"' + $portFile + '"'), $session, $token, $runtimeHash, "$Seed", 'A,B,C,D'
) -WorkingDirectory $suiteDir -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
$null = $relay.Handle

$handles = @()
$replayHandle = $null
$passed = $false; $failure = $null; $resA = $null; $resReplay = $null
try {
    $pDead = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $pDead) { throw 'RunRelay (4p) failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "[4p-coop-run] RunRelay listening on 127.0.0.1:$port"

    foreach ($p in $players) {
        $handles += (Start-Peer4 -Player $p -Port $port -FastMode ($p -ne 'A') -RunMode 'auto' -ReplayPath '')
        Start-Sleep -Seconds 2
    }

    $dead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $dead) {
        $allDone = $true
        foreach ($h in $handles) {
            if (!(Test-Path -LiteralPath $h.resultPath -PathType Leaf)) {
                $allDone = $false
                if ($h.process.HasExited) { throw "Game $($h.player) exited prematurely ($($h.process.ExitCode))" }
            }
        }
        if ($allDone) { break }
        Start-Sleep -Milliseconds 250
    }
    foreach ($h in $handles) {
        if (!(Test-Path -LiteralPath $h.resultPath -PathType Leaf)) { throw "Timed out waiting for Game $($h.player)" }
    }
    foreach ($h in $handles) { Stop-Peer4 $h }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw "RunRelay exited with $($relay.ExitCode)" }

    $results = @{}
    foreach ($h in $handles) {
        $r = Get-Content -LiteralPath $h.resultPath -Raw | ConvertFrom-Json
        if ($r.status -ne 'passed') { throw "Game $($h.player) failed: $($r.failure)" }
        $results[$h.player] = $r
    }
    $resA = $results['A']
    $baseHashes = ($resA.completedHashes -join ',')
    foreach ($p in @('B', 'C', 'D')) {
        if (($results[$p].completedHashes -join ',') -cne $baseHashes) { throw "Peer $p hashes diverged from A" }
    }
    Write-Host "[4p-coop-run] 4-player TCP PASSED (phase=$($resA.finalPhase), floor=$($resA.finalFloor), boundaries=$(@($resA.completedHashes).Count))"

    # Copy screenshot from A
    $cPng = Join-Path $handles[0].runtime 'coop-run-floor4-combat.png'
    if (Test-Path -LiteralPath $cPng) { Copy-Item -LiteralPath $cPng -Destination (Join-Path $repo 'dist/coop-run-4p-combat.png') -Force }

    # 2x unified offline replay in a 5th isolated game process
    $replayHandle = Start-Peer4 -Player 'A' -Port 0 -FastMode $true -RunMode 'replay' -ReplayPath $replayFrames
    $rDead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $rDead) {
        if (Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf) { break }
        if ($replayHandle.process.HasExited -and !(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) {
            throw "4p replay exited prematurely ($($replayHandle.process.ExitCode))"
        }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) { throw 'Timed out waiting for 4p replay' }
    Stop-Peer4 $replayHandle
    $resReplay = Get-Content -LiteralPath $replayHandle.resultPath -Raw | ConvertFrom-Json
    if ($resReplay.status -ne 'passed') { throw "4p replay failed: $($resReplay.failure)" }
    if (($resReplay.completedHashes -join ',') -cne $baseHashes) { throw '4p replay hashes diverged' }
    Write-Host '[4p-coop-run] 2x unified offline replay PASSED!'
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    foreach ($h in $handles) { Stop-Peer4 $h }
    Stop-Peer4 $replayHandle
    if ($relay -and !$relay.HasExited) { try { Stop-Process -Id $relay.Id -Force; $null = $relay.WaitForExit(5000) } catch { } }
}

$summary = [ordered]@{
    status = if ($passed) { 'passed' } else { 'failed' }
    scope = 'coop-4player-all-classes-real-game'
    seed = $Seed
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    failure = $failure
    finalPhase = if ($resA) { $resA.finalPhase } else { 'NONE' }
    finalFloor = if ($resA) { $resA.finalFloor } else { 0 }
    combatsCompleted = if ($resA) { $resA.combatsCompleted } else { 0 }
    committedBoundaries = if ($resA) { @($resA.completedHashes).Count } else { 0 }
    players = if ($resA) { $resA.players } else { $null }
    replayChecks = if ($resReplay) { $resReplay.checks } else { @() }
}
$dest = Join-Path $repo 'dist/coop-run-4player.json'
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $dest -Encoding utf8
if (!$passed) { throw "4-player co-op run FAILED: $failure (report: $dest)" }
Write-Host "4-Player All-Classes Co-op Run + 2x Replay PASSED: $dest"
