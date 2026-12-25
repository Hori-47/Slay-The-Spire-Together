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
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture 'native-run-v1'

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$suiteDir = Join-Path $workRoot "native-bridge-$session"
New-Item -ItemType Directory -Path $suiteDir | Out-Null
$portFile = Join-Path $suiteDir 'port.txt'
$relayOut = Join-Path $suiteDir 'relay.stdout.log'
$relayErr = Join-Path $suiteDir 'relay.stderr.log'

function Start-BridgePeer {
    param([string]$Player, [int]$Port)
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
        '-Dspirecoop.harness=native-run-v1',
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $session),
        ('-Dspirecoop.networkPlayer=' + $Player),
        ('-Dspirecoop.networkPort=' + $Port),
        ('-Dspirecoop.networkToken=' + $token),
        '-jar', 'ModTheSpire.jar', '--skip-launcher', '--skip-intro', '--mods', 'basemod,spirecoop'
    )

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

function Stop-BridgePeer($h) {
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
$passed = $false; $failure = $null; $resA = $null; $resB = $null
try {
    $pDead = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relay.HasExited -or [DateTime]::UtcNow -ge $pDead) { throw 'NativeRunRelay failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "[native-bridge] NativeRunRelay listening on 127.0.0.1:$port"

    $handles += (Start-BridgePeer -Player 'A' -Port $port)
    Start-Sleep -Seconds 2
    $handles += (Start-BridgePeer -Player 'B' -Port $port)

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
    foreach ($h in $handles) { Stop-BridgePeer $h }
    if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw "NativeRunRelay exited with $($relay.ExitCode)" }

    $resA = Get-Content -LiteralPath $handles[0].resultPath -Raw | ConvertFrom-Json
    $resB = Get-Content -LiteralPath $handles[1].resultPath -Raw | ConvertFrom-Json
    if ($resA.status -ne 'passed') { throw "Game A failed: $($resA.failure)" }
    if ($resB.status -ne 'passed') { throw "Game B failed: $($resB.failure)" }
    if ($resA.nativeMapHash -ne $resB.nativeMapHash) { throw 'Native map hash mismatch!' }
    if (($resA.committedHashes -join ',') -ne ($resB.committedHashes -join ',')) {
        throw 'Native combat bridge SHA-256 mismatch between A and B!'
    }
    if (!$resA.act4BlockedWhenPartial -or !$resA.act4UnlockedWhenAll) {
        throw 'Act 4 all-players 3-key rule check failed!'
    }
    $srcCombatImg = Join-Path $handles[0].runtime 'native-vanilla-combat.png'
    if (Test-Path -LiteralPath $srcCombatImg -PathType Leaf) {
        Copy-Item -LiteralPath $srcCombatImg -Destination (Join-Path $repo 'dist/native-vanilla-combat.png') -Force
    }
    $srcImg = Join-Path $handles[0].runtime 'native-vanilla-rewards.png'
    if (Test-Path -LiteralPath $srcImg -PathType Leaf) {
        Copy-Item -LiteralPath $srcImg -Destination (Join-Path $repo 'dist/native-vanilla-rewards.png') -Force
    }
    Write-Host "[native-bridge] 2-player FULL NATIVE MAP -> COMBAT -> REWARDS -> ACT4-KEYS PASSED ($($resA.committedCount) sync+combat hashes, $($resA.rewardItemCount) native rewards)!"
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    foreach ($h in $handles) { Stop-BridgePeer $h }
    try { if (!$relay.HasExited) { $relay.Kill() } } catch { }
}

$reportPath = Join-Path $repo 'dist/native-full-bridge.json'
$report = [ordered]@{
    status = $(if ($passed) { 'passed' } else { 'failed' })
    scope = 'stage5-native-map-to-combat-to-rewards-and-act4-3keys'
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    nativeMapHash = $(if ($resA) { $resA.nativeMapHash } else { $null })
    committedCount = $(if ($resA) { $resA.committedCount } else { 0 })
    rewardItemCount = $(if ($resA) { $resA.rewardItemCount } else { 0 })
    postCombatRunRng = $(if ($resA) { $resA.postCombatRunRng } else { $null })
    act4BlockedWhenPartial = $(if ($resA) { $resA.act4BlockedWhenPartial } else { $false })
    act4UnlockedWhenAll = $(if ($resA) { $resA.act4UnlockedWhenAll } else { $false })
    sawLiveEnergy3 = $(if ($resA) { $resA.sawLiveEnergy3 } else { $false })
    sawEnabledEndTurn = $(if ($resA) { $resA.sawEnabledEndTurn } else { $false })
    sawEnemyDamageTaken = $(if ($resA) { $resA.sawEnemyDamageTaken } else { $false })
    combatShotDone = $(if ($resA) { $resA.combatShotDone } else { $false })
    rewardShotDone = $(if ($resA) { $resA.rewardShotDone } else { $false })
    failure = $failure
}
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $reportPath -Encoding UTF8
if (!$passed) { throw "Stage 5 Native Full Bridge Test FAILED: $failure (report: $reportPath)" }
Write-Host "Stage 5 Native Full Bridge Test PASSED: $reportPath"