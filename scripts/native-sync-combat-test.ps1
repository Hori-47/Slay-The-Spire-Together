param(
    [string]$SettingsFile = '',
    [ValidateRange(60, 600)][int]$TimeoutSeconds = 240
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
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture 'native-sync-v1'

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$suiteDir = Join-Path $workRoot "native-sync-$session"
New-Item -ItemType Directory -Path $suiteDir | Out-Null
$portFile = Join-Path $suiteDir 'port.txt'
$relayOut = Join-Path $suiteDir 'relay.stdout.log'
$relayErr = Join-Path $suiteDir 'relay.stderr.log'
$replayFrames = Join-Path $suiteDir 'native-run-replay.frames'

function Start-NativePeer {
    param([string]$Player, [int]$Port, [bool]$FastMode, [string]$ReplayPath)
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
        '-Dspirecoop.harness=native-sync-v1',
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $session),
        ('-Dspirecoop.networkPlayer=' + $Player)
    )
    if ($ReplayPath) {
        $argsList += ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
    } else {
        $argsList += @(
            ('-Dspirecoop.networkPort=' + $Port),
            ('-Dspirecoop.networkToken=' + $token)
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

function Stop-NativePeer($h) {
    if ($null -eq $h) { return }
    try { if (!$h.process.HasExited) { $h.process.Kill(); $null = $h.process.WaitForExit(5000) } } catch { }
    try {
        if ($h.outTask.Wait(2000)) { [IO.File]::WriteAllText($h.stdoutFile, $h.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($h.errTask.Wait(2000)) { [IO.File]::WriteAllText($h.stderrFile, $h.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

$relay = Start-Process -FilePath $javaExe -ArgumentList @(
    '-cp', ('"' + $artifact + '"'),
    'io.spirecoop.transport.NativeRunRelay',
    ('"' + $portFile + '"'), $session, $token, $runtimeHash, 'A,B'
) -WorkingDirectory $suiteDir -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
$null = $relay.Handle

$handles = @()
$replayHandle = $null
$passed = $false; $failure = $null; $resA = $null; $resReplay = $null
try {
    $pDead = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $pDead) { throw 'NativeRunRelay failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "[native-sync] NativeRunRelay listening on 127.0.0.1:$port"

    $handles += (Start-NativePeer -Player 'A' -Port $port -FastMode $false -ReplayPath '')
    Start-Sleep -Seconds 2
    $handles += (Start-NativePeer -Player 'B' -Port $port -FastMode $true -ReplayPath '')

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
    foreach ($h in $handles) { Stop-NativePeer $h }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw "NativeRunRelay exited with $($relay.ExitCode)" }

    $resA = Get-Content -LiteralPath $handles[0].resultPath -Raw | ConvertFrom-Json
    $resB = Get-Content -LiteralPath $handles[1].resultPath -Raw | ConvertFrom-Json
    if ($resA.status -ne 'passed') { throw "Game A failed: $($resA.failure)" }
    if ($resB.status -ne 'passed') { throw "Game B failed: $($resB.failure)" }
    if (($resA.committedHashes -join ',') -ne ($resB.committedHashes -join ',')) {
        throw 'Live TCP committedHashes mismatch between A and B!'
    }
    Write-Host "[native-sync] 2-player real STS1 continuous RunRngSet + CombatStateSynchronizer TCP PASSED ($($resA.committedCount) sync+combat hashes)"

    # 2x deterministic offline replay
    $replayHandle = Start-NativePeer -Player 'A' -Port 0 -FastMode $true -ReplayPath $replayFrames
    $rDead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $rDead -and !(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) {
        if ($replayHandle.process.HasExited) { throw "Replay exited prematurely ($($replayHandle.process.ExitCode))" }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $replayHandle.resultPath -PathType Leaf)) { throw 'Timed out waiting for replay' }
    Stop-NativePeer $replayHandle
    $resReplay = Get-Content -LiteralPath $replayHandle.resultPath -Raw | ConvertFrom-Json
    if ($resReplay.status -ne 'passed') { throw "Replay failed: $($resReplay.failure)" }
    if (($resReplay.committedHashes -join ',') -ne ($resA.committedHashes -join ',')) {
        throw 'Replay hashes differ from live 2-process TCP hashes!'
    }
    Write-Host '[native-sync] 2x offline replay PASSED!'
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    foreach ($h in $handles) { Stop-NativePeer $h }
    Stop-NativePeer $replayHandle
    try { if (!$relay.HasExited) { $relay.Kill() } } catch { }
}

$reportPath = Join-Path $repo 'dist/native-sync-combat.json'
$report = [ordered]@{
    status = $(if ($passed) { 'passed' } else { 'failed' })
    scope = 'stage2-native-sync-2combat-continuous-rng'
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    committedCount = $(if ($resA) { $resA.committedCount } else { 0 })
    rngAfterCombat1 = $(if ($resA) { $resA.rngAfterCombat1 } else { $null })
    rngAfterCombat2 = $(if ($resA) { $resA.rngAfterCombat2 } else { $null })
    replayFile = $replayFrames
    failure = $failure
}
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $reportPath -Encoding UTF8
if (!$passed) { throw "Stage 2 Native Sync Combat Test FAILED: $failure (report: $reportPath)" }
Write-Host "Stage 2 Native Sync Combat Test PASSED: $reportPath"