param(
    [string]$SettingsFile = '',
    [long]$Seed = 20261229,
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
$suiteDir = Join-Path $workRoot "coop-vanilla15-$session"
New-Item -ItemType Directory -Path $suiteDir | Out-Null
$portFile = Join-Path $suiteDir 'port.txt'
$relayOut = Join-Path $suiteDir 'relay.stdout.log'
$relayErr = Join-Path $suiteDir 'relay.stderr.log'
$replayFrames = Join-Path $suiteDir 'run-replay.frames'
$saveOutFile = Join-Path $suiteDir 'coop-run-v15.save'
$players = @('A', 'B')

function Start-PeerV15 {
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
        '-Dspirecoop.roster=A,B',
        '-Dspirecoop.targetActs=4',
        '-Dspirecoop.ascension=1',
        '-Dspirecoop.mapMode=vanilla15',
        '-Dspirecoop.stopAfterFloor=2',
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

function Stop-PeerV15($h) {
    if ($null -eq $h) { return }
    try { if (!$h.process.HasExited) { $h.process.Kill(); $null = $h.process.WaitForExit(5000) } } catch { }
    try {
        if ($h.outTask.Wait(2000)) { [IO.File]::WriteAllText($h.stdoutFile, $h.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($h.errTask.Wait(2000)) { [IO.File]::WriteAllText($h.stderrFile, $h.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

$relay = Start-Process -FilePath $javaExe -ArgumentList @(
    '-Dspirecoop.targetActs=4',
    '-Dspirecoop.ascension=1',
    '-Dspirecoop.mapMode=vanilla15',
    ('-Dspirecoop.saveOutFile="' + $saveOutFile + '"'),
    '-cp', ('"' + $artifact + '"'),
    'io.spirecoop.transport.RunRelay',
    ('"' + $portFile + '"'), $session, $token, $runtimeHash, "$Seed", 'A,B'
) -WorkingDirectory $suiteDir -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
$null = $relay.Handle

$handles = @()
$replayHandle = $null
$passed = $false; $failure = $null; $resA = $null; $resReplay = $null
try {
    $pDead = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $pDead) { throw 'RunRelay (vanilla15) failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "[vanilla15-run] RunRelay listening on 127.0.0.1:$port"

    foreach ($p in $players) {
        $handles += (Start-PeerV15 -Player $p -Port $port -FastMode ($p -ne 'A') -RunMode 'auto' -ReplayPath '')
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
    foreach ($h in $handles) { Stop-PeerV15 $h }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw "RunRelay exited with $($relay.ExitCode)" }

    $results = @{}
    foreach ($h in $handles) {
        $r = Get-Content -LiteralPath $h.resultPath -Raw | ConvertFrom-Json
        if ($r.status -ne 'passed') { throw "Game $($h.player) failed: $($r.failure)" }
        $results[$h.player] = $r
    }
    $resA = $results['A']
    $resB = $results['B']
    if ($resA.finalPhase -ne 'MAP_SELECT' -or [int]$resA.finalFloor -lt 2) {
        throw "Expected MAP_SELECT at floor >= 2, got $($resA.finalPhase) floor=$($resA.finalFloor)"
    }
    if (($resA.completedHashes -join ',') -ne ($resB.completedHashes -join ',')) {
        throw 'Hash mismatch between A and B!'
    }
    if (!(Test-Path -LiteralPath $saveOutFile -PathType Leaf)) { throw 'Missing exported vanilla15 save snapshot' }
    foreach ($img in @('coop-run-neow.png', 'coop-run-7col-map.png')) {
        $srcImg = Join-Path $handles[0].runtime $img
        if (Test-Path -LiteralPath $srcImg -PathType Leaf) {
            Copy-Item -LiteralPath $srcImg -Destination (Join-Path $repo "dist/$img") -Force
        }
    }
    Write-Host "[vanilla15-run] 2-player VANILLA_15 (Neow + 7-Col Map + A1 + 4-Act + Save) TCP PASSED (floor=$($resA.finalFloor), boundaries=$($resA.committedBoundaries))"

    # 2x offline replay
    $replayHandle = Start-PeerV15 -Player 'A' -Port 0 -FastMode $true -RunMode 'replay' -ReplayPath $replayFrames
    $rDead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $rDead -and !(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) {
        if ($replayHandle.process.HasExited) { throw "Replay exited prematurely ($($replayHandle.process.ExitCode))" }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) { throw 'Timed out waiting for replay' }
    Stop-PeerV15 $replayHandle
    $resReplay = Get-Content -LiteralPath $replayHandle.resultPath -Raw | ConvertFrom-Json
    if ($resReplay.status -ne 'passed') { throw "Replay failed: $($resReplay.failure)" }
    if (($resReplay.completedHashes -join ',') -ne ($resA.completedHashes -join ',')) {
        throw 'Replay hashes differ from live TCP hashes!'
    }
    Write-Host '[vanilla15-run] 2x unified offline replay PASSED!'
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    foreach ($h in $handles) { Stop-PeerV15 $h }
    Stop-PeerV15 $replayHandle
    try { if (!$relay.HasExited) { $relay.Kill() } } catch { }
}

$reportPath = Join-Path $repo 'dist/coop-run-vanilla15.json'
$report = [ordered]@{
    status = $(if ($passed) { 'passed' } else { 'failed' })
    scope = 'coop-run-vanilla15-neow-7col-map'
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    mapMode = 'VANILLA_15'
    targetActs = 4
    ascensionLevel = 1
    seed = $Seed
    finalPhase = $(if ($resA) { $resA.finalPhase } else { $null })
    finalFloor = $(if ($resA) { $resA.finalFloor } else { 0 })
    committedBoundaries = $(if ($resA) { $resA.committedBoundaries } else { 0 })
    saveFile = $saveOutFile
    replayFile = $replayFrames
    failure = $failure
}
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $reportPath -Encoding UTF8
if (!$passed) { throw "VANILLA_15 Co-op Run Test FAILED: $failure (report: $reportPath)" }
Write-Host "VANILLA_15 (Neow + 7-Col Map + A1 + Save + 2x Replay) PASSED: $reportPath"
