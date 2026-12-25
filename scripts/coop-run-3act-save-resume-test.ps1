param(
    [string]$SettingsFile = '',
    [long]$Seed = 20261225,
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

$suiteId = [Guid]::NewGuid().ToString('N')
$suiteDir = Join-Path $workRoot "coop-3act-saveresume-$suiteId"
New-Item -ItemType Directory -Path $suiteDir | Out-Null
$saveFile = Join-Path $suiteDir 'coop-run-act2.save'

function Start-RunPeerGame {
    param(
        [string]$Player, [string]$Session, [string]$Token, [int]$Port, [bool]$FastMode,
        [string]$RunMode, [int]$TargetActs, [int]$StopAfterAct, [string]$AutoBranch,
        [string]$LoadSave, [string]$ReplayPath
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
        ('-Dspirecoop.coopRun=' + $RunMode),
        '-Dspirecoop.roster=A,B',
        ('-Dspirecoop.targetActs=' + $TargetActs),
        ('-Dspirecoop.stopAfterAct=' + $StopAfterAct),
        ('-Dspirecoop.autoBranch=' + $AutoBranch),
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $Session)
    )
    if ($LoadSave) { $argsList += ('-Dspirecoop.loadSaveFile="' + $LoadSave + '"') }
    if ($ReplayPath) {
        $argsList += ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
    } else {
        $argsList += @(
            ('-Dspirecoop.networkPlayer=' + $Player),
            ('-Dspirecoop.networkPort=' + $Port),
            ('-Dspirecoop.networkToken=' + $Token),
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
    $outTask = $proc.StandardOutput.ReadToEndAsync()
    $errTask = $proc.StandardError.ReadToEndAsync()
    return @{
        player = $Player; runId = $runId; runtime = $runtime
        resultPath = (Join-Path $runtime "result-$runId.json")
        stdoutFile = (Join-Path $runtime "game-$runId.stdout.log")
        stderrFile = (Join-Path $runtime "game-$runId.stderr.log")
        process = $proc; outTask = $outTask; errTask = $errTask
    }
}

function Stop-Game($h) {
    if ($null -eq $h) { return }
    try { if (!$h.process.HasExited) { $h.process.Kill(); $null = $h.process.WaitForExit(5000) } } catch { }
    try {
        if ($h.outTask.Wait(2000)) { [IO.File]::WriteAllText($h.stdoutFile, $h.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($h.errTask.Wait(2000)) { [IO.File]::WriteAllText($h.stderrFile, $h.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

function Run-PhaseSession {
    param([string]$Label, [int]$TargetActs, [int]$StopAfterAct, [string]$AutoBranch, [string]$LoadSave, [string]$SaveOut)
    $session = [Guid]::NewGuid().ToString('N')
    $token = [Guid]::NewGuid().ToString('N')
    $dir = Join-Path $suiteDir $Label
    New-Item -ItemType Directory -Path $dir | Out-Null
    $portFile = Join-Path $dir 'port.txt'
    $relayOut = Join-Path $dir 'relay.stdout.log'
    $relayErr = Join-Path $dir 'relay.stderr.log'
    $replayFrames = Join-Path $dir 'run-replay.frames'

    $relayArgs = @("-Dspirecoop.targetActs=$TargetActs")
    if ($LoadSave) { $relayArgs += ('-Dspirecoop.loadSaveFile="' + $LoadSave + '"') }
    if ($SaveOut) { $relayArgs += ('-Dspirecoop.saveOutFile="' + $SaveOut + '"') }
    $relayArgs += @('-cp', ('"' + $artifact + '"'), 'io.spirecoop.transport.RunRelay',
        ('"' + $portFile + '"'), $session, $token, $runtimeHash, "$Seed", 'A,B')

    $relay = Start-Process -FilePath $javaExe -ArgumentList $relayArgs -WorkingDirectory $dir `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
    $null = $relay.Handle
    $gA = $null; $gB = $null
    try {
        $pDead = [DateTime]::UtcNow.AddSeconds(15)
        while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
            if ($relay.HasExited -or [DateTime]::UtcNow -ge $pDead) { throw "RunRelay ($Label) failed to start" }
            Start-Sleep -Milliseconds 100
        }
        $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
        Write-Host "[$Label] RunRelay listening on 127.0.0.1:$port"

        $gA = Start-RunPeerGame -Player 'A' -Session $session -Token $token -Port $port -FastMode $false `
            -RunMode 'auto' -TargetActs $TargetActs -StopAfterAct $StopAfterAct -AutoBranch $AutoBranch -LoadSave $LoadSave -ReplayPath ''
        Start-Sleep -Seconds 2
        $gB = Start-RunPeerGame -Player 'B' -Session $session -Token $token -Port $port -FastMode $true `
            -RunMode 'auto' -TargetActs $TargetActs -StopAfterAct $StopAfterAct -AutoBranch $AutoBranch -LoadSave $LoadSave -ReplayPath ''

        $dead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
        while ([DateTime]::UtcNow -lt $dead) {
            if ((Test-Path -LiteralPath $gA.resultPath -PathType Leaf) -and (Test-Path -LiteralPath $gB.resultPath -PathType Leaf)) { break }
            if ($gA.process.HasExited -and !(Test-Path -LiteralPath $gA.resultPath -PathType Leaf)) { throw "[$Label] Game A exited prematurely ($($gA.process.ExitCode))" }
            if ($gB.process.HasExited -and !(Test-Path -LiteralPath $gB.resultPath -PathType Leaf)) { throw "[$Label] Game B exited prematurely ($($gB.process.ExitCode))" }
            Start-Sleep -Milliseconds 250
        }
        if (!(Test-Path -LiteralPath $gA.resultPath -PathType Leaf) -or !(Test-Path -LiteralPath $gB.resultPath -PathType Leaf)) {
            throw "[$Label] Timed out waiting for results"
        }
        Stop-Game $gA; Stop-Game $gB
        if (!$relay.WaitForExit(10000) -or $relay.ExitCode -ne 0) { throw "[$Label] RunRelay exited with $($relay.ExitCode)" }

        $resA = Get-Content -LiteralPath $gA.resultPath -Raw | ConvertFrom-Json
        $resB = Get-Content -LiteralPath $gB.resultPath -Raw | ConvertFrom-Json
        if ($resA.status -ne 'passed') { throw "[$Label] Game A failed: $($resA.failure)" }
        if ($resB.status -ne 'passed') { throw "[$Label] Game B failed: $($resB.failure)" }
        if (($resA.completedHashes -join ',') -cne ($resB.completedHashes -join ',')) { throw "[$Label] Peer hashes diverged" }
        Write-Host "[$Label] TCP PASSED (act=$($resA.finalAct), floor=$($resA.finalFloor), phase=$($resA.finalPhase), boundaries=$(@($resA.completedHashes).Count))"
        return @{ session = $session; resA = $resA; replay = $replayFrames; dir = $dir }
    } finally {
        Stop-Game $gA; Stop-Game $gB
        if ($relay -and !$relay.HasExited) { try { Stop-Process -Id $relay.Id -Force; $null = $relay.WaitForExit(5000) } catch { } }
    }
}

$passed = $false; $failure = $null; $s1 = $null; $s2 = $null; $resReplay2 = $null; $replayGame = $null
try {
    # Session 1: Act 1 via Shop + Event + Elite + Act 1 Boss + Boss Relic -> Advance to Act 2 & Save to disk!
    $s1 = Run-PhaseSession -Label 'session1-act1-shop-event-save' -TargetActs 3 -StopAfterAct 1 -AutoBranch 'shop' -LoadSave '' -SaveOut $saveFile
    if (!(Test-Path -LiteralPath $saveFile -PathType Leaf)) { throw "Save file was not created at $saveFile" }
    $saveSha = (Get-FileHash -LiteralPath $saveFile -Algorithm SHA256).Hash.ToLowerInvariant()
    Write-Host "Saved multiplayer run snapshot at Act 2 boundary: $saveFile (sha256=$saveSha)"

    # Session 2: Brand-new processes load coop-run-act2.save -> Act 2 (Chosen/Mugger, Rest, Treasure, ShelledParasite Boss + Boss Relic) -> Act 3 (Spiker/Repulsor, Rest, OrbWalker Boss -> RUN_VICTORY)!
    $s2 = Run-PhaseSession -Label 'session2-act2-act3-resumed' -TargetActs 3 -StopAfterAct 0 -AutoBranch 'rest' -LoadSave $saveFile -SaveOut ''
    if ($s2.resA.finalPhase -ne 'RUN_VICTORY' -or $s2.resA.finalAct -ne 3 -or $s2.resA.finalFloor -ne 12) {
        throw "Resumed session did not finish Act 3 Boss Victory"
    }

    # Verify 2x offline replay of the resumed Act 2 + Act 3 session from the exact save file!
    $replayGame = Start-RunPeerGame -Player 'A' -Session $s2.session -Token '' -Port 0 -FastMode $true `
        -RunMode 'replay' -TargetActs 3 -StopAfterAct 0 -AutoBranch 'rest' -LoadSave $saveFile -ReplayPath $s2.replay
    $rDead = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $rDead) {
        if (Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf) { break }
        if ($replayGame.process.HasExited -and !(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) {
            throw "Resumed replay exited prematurely ($($replayGame.process.ExitCode))"
        }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) { throw 'Timed out waiting for resumed Act 2+3 replay' }
    Stop-Game $replayGame
    $resReplay2 = Get-Content -LiteralPath $replayGame.resultPath -Raw | ConvertFrom-Json
    if ($resReplay2.status -ne 'passed') { throw "Resumed replay failed: $($resReplay2.failure)" }
    if (($resReplay2.completedHashes -join ',') -cne ($s2.resA.completedHashes -join ',')) { throw 'Resumed replay hashes diverged' }
    Write-Host 'Resumed Act 2 + Act 3 2x offline replay PASSED!'
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    Stop-Game $replayGame
}

$summary = [ordered]@{
    status = if ($passed) { 'passed' } else { 'failed' }
    scope = 'coop-3act-save-resume-real-game'
    seed = $Seed
    artifactSha256 = $artifactHash
    runtimeSha256 = $runtimeHash
    failure = $failure
    saveFile = $saveFile
    saveSha256 = if (Test-Path -LiteralPath $saveFile) { (Get-FileHash -LiteralPath $saveFile -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
    session1Act = if ($s1) { $s1.resA.finalAct } else { 0 }
    session1Floor = if ($s1) { $s1.resA.finalFloor } else { 0 }
    session1Boundaries = if ($s1) { @($s1.resA.completedHashes).Count } else { 0 }
    session1RelicsA = if ($s1) { $s1.resA.playerARelics } else { @() }
    session1EnergyMasterA = if ($s1) { $s1.resA.playerAEnergyMaster } else { 0 }
    session2FinalPhase = if ($s2) { $s2.resA.finalPhase } else { 'NONE' }
    session2FinalAct = if ($s2) { $s2.resA.finalAct } else { 0 }
    session2FinalFloor = if ($s2) { $s2.resA.finalFloor } else { 0 }
    session2CombatsTotal = if ($s2) { $s2.resA.combatsCompleted } else { 0 }
    session2Boundaries = if ($s2) { @($s2.resA.completedHashes).Count } else { 0 }
    session2RelicsA = if ($s2) { $s2.resA.playerARelics } else { @() }
    session2EnergyMasterA = if ($s2) { $s2.resA.playerAEnergyMaster } else { 0 }
    session2RelicsB = if ($s2) { $s2.resA.playerBRelics } else { @() }
    session2EnergyMasterB = if ($s2) { $s2.resA.playerBEnergyMaster } else { 0 }
    resumedReplayChecks = if ($resReplay2) { $resReplay2.checks } else { @() }
}
$dest = Join-Path $repo 'dist/coop-run-3act-save-resume.json'
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $dest -Encoding utf8
if (!$passed) { throw "3-Act Save/Resume co-op run FAILED: $failure (report: $dest)" }
Write-Host "3-Act Co-op Run (Shop+Event+BossRelics+Save/Resume+Act2+Act3+2x Replay) PASSED: $dest"
