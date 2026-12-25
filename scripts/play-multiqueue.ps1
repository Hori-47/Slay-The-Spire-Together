param(
    [ValidateSet('auto', 'local', 'host', 'join')][string]$Mode = 'local',
    [string]$Address = '127.0.0.1',
    [string]$InviteFile = '',
    [string]$SettingsFile = '',
    [ValidateRange(60, 1800)][int]$TimeoutSeconds = 240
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
foreach ($req in @($gameJar, $javaExe, $settings.modTheSpireJar, $settings.baseModJar)) {
    if (!(Test-Path -LiteralPath $req -PathType Leaf)) { throw "Missing dependency: $req" }
}

$workRoot = if ($settings.PSObject.Properties.Name -contains 'workDir') { [string]$settings.workDir } else { Join-Path $repo 'work' }
if (![IO.Path]::IsPathRooted($workRoot)) { $workRoot = Join-Path $repo $workRoot }
$workRoot = [IO.Path]::GetFullPath($workRoot)

$Fixture = 'arena-coop'
$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$fpCode = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'runtime-fingerprint.ps1'), [Text.Encoding]::UTF8)
. ([scriptblock]::Create($fpCode))
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar $gameJar -BaseModJar $settings.baseModJar `
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture $Fixture

function Start-ArenaGame {
    param(
        [string]$Player,
        [string]$Session,
        [string]$Token,
        [string]$RemoteHost,
        [int]$Port,
        [bool]$FastMode,
        [string]$ArenaMode,
        [string]$ReplayPath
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
        ('-Dspirecoop.mqFixture=' + $Fixture),
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $Session)
    )
    if ($ReplayPath) {
        $argsList += @(
            '-Dspirecoop.harness=multi-queue-v1',
            ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
        )
    } else {
        $argsList += @(
            ('-Dspirecoop.mqArena=' + $ArenaMode),
            ('-Dspirecoop.networkPlayer=' + $Player),
            ('-Dspirecoop.networkPort=' + $Port),
            ('-Dspirecoop.networkToken=' + $Token),
            ('-Dspirecoop.remoteHost=' + $RemoteHost)
        )
    }
    $argsList += @('-jar', 'ModTheSpire.jar', '--skip-launcher', '--skip-intro', '--mods', 'basemod,spirecoop')

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = Join-Path $runtime 'jre/bin/java.exe'
    $psi.Arguments = ($argsList -join ' ')
    $psi.WorkingDirectory = $runtime
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = ($ArenaMode -ne 'manual')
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

function Stop-ArenaGame($handle) {
    if ($null -eq $handle) { return }
    try { if (!$handle.process.HasExited) { $handle.process.Kill(); $null = $handle.process.WaitForExit(5000) } } catch { }
    try {
        if ($handle.outTask.Wait(2000)) { [IO.File]::WriteAllText($handle.stdoutFile, $handle.outTask.Result, [Text.UTF8Encoding]::new($false)) }
        if ($handle.errTask.Wait(2000)) { [IO.File]::WriteAllText($handle.stderrFile, $handle.errTask.Result, [Text.UTF8Encoding]::new($false)) }
    } catch { }
}

if ($Mode -eq 'join') {
    if (!$InviteFile -or !(Test-Path -LiteralPath $InviteFile -PathType Leaf)) { throw 'Missing -InviteFile for join mode' }
    $invite = Get-Content -LiteralPath $InviteFile -Raw | ConvertFrom-Json
    if ($invite.runtimeSha256 -cne $runtimeHash) { throw 'Local runtime fingerprint does not match host invite' }
    $gameB = Start-ArenaGame -Player 'B' -Session $invite.session -Token $invite.token -RemoteHost $invite.address `
        -Port ([int]$invite.port) -FastMode $true -ArenaMode 'manual' -ReplayPath ''
    Write-Host "Joined host $($invite.address):$($invite.port) as Player B. Close window when finished."
    $gameB.process.WaitForExit()
    Stop-ArenaGame $gameB
    return
}

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$runDir = Join-Path $workRoot "mq-arena-$Mode-$session"
New-Item -ItemType Directory -Path $runDir | Out-Null
$portFile = Join-Path $runDir 'port.txt'
$relayOut = Join-Path $runDir 'relay.stdout.log'
$relayErr = Join-Path $runDir 'relay.stderr.log'
$replayFrames = Join-Path $runDir 'scheduler-replay.frames'

$relayProc = $null
$gameA = $null
$gameB = $null
$replayGame = $null
$passed = $false
$failure = $null
$resA = $null
$resB = $null
$resReplay = $null

try {
    $bindAddr = if ($Mode -eq 'host') { $Address } else { '127.0.0.1' }
    $relayArgs = @("-Dspirecoop.bindAddress=$bindAddr", '-cp', ('"' + $artifact + '"'),
        'io.spirecoop.transport.SchedulerRelay', ('"' + $portFile + '"'), $session, $token, $runtimeHash, '1', 'A,B')
    $relayProc = Start-Process -FilePath $javaExe -ArgumentList $relayArgs -WorkingDirectory $runDir `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
    $null = $relayProc.Handle
    $portDeadline = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relayProc.HasExited -or [DateTime]::UtcNow -ge $portDeadline) { throw 'SchedulerRelay failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "Multi-Queue Arena SchedulerRelay listening on ${bindAddr}:${port} (mode=$Mode)"

    if ($Mode -eq 'host') {
        $invitePath = Join-Path $repo 'dist/mq-lan-invite.json'
        @{ address = $Address; port = $port; session = $session; token = $token; runtimeSha256 = $runtimeHash; fixture = $Fixture } |
            ConvertTo-Json | Set-Content -LiteralPath $invitePath -Encoding utf8
        Write-Host "LAN invite written to $invitePath (send to Player B to run with -Mode join -InviteFile ...)"
        $gameA = Start-ArenaGame -Player 'A' -Session $session -Token $token -RemoteHost $Address -Port $port -FastMode $false -ArenaMode 'manual' -ReplayPath ''
        $gameA.process.WaitForExit()
        return
    }

    $arenaMode = if ($Mode -eq 'auto') { 'auto' } else { 'manual' }
    $gameA = Start-ArenaGame -Player 'A' -Session $session -Token $token -RemoteHost '127.0.0.1' -Port $port -FastMode $false -ArenaMode $arenaMode -ReplayPath ''
    Start-Sleep -Seconds 2
    $gameB = Start-ArenaGame -Player 'B' -Session $session -Token $token -RemoteHost '127.0.0.1' -Port $port -FastMode $true -ArenaMode $arenaMode -ReplayPath ''

    if ($Mode -eq 'local') {
        Write-Host "Launched two interactive Multi-Queue Arena windows (A & B). Use Alt+Tab to switch."
        Write-Host "Controls: 1-9/click = Card or Discard Choice | Tab/click enemy = Target | F1-F3/click = Potion | E = End Turn"
        $TimeoutSeconds = 1800
    }

    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        $doneA = Test-Path -LiteralPath $gameA.resultPath -PathType Leaf
        $doneB = Test-Path -LiteralPath $gameB.resultPath -PathType Leaf
        if ($doneA -and $doneB) { break }
        if ($gameA.process.HasExited -and !(Test-Path -LiteralPath $gameA.resultPath -PathType Leaf)) { throw "Game A exited prematurely ($($gameA.process.ExitCode))" }
        if ($gameB.process.HasExited -and !(Test-Path -LiteralPath $gameB.resultPath -PathType Leaf)) { throw "Game B exited prematurely ($($gameB.process.ExitCode))" }
        Start-Sleep -Milliseconds 250
    }
    if (!(Test-Path -LiteralPath $gameA.resultPath -PathType Leaf) -or !(Test-Path -LiteralPath $gameB.resultPath -PathType Leaf)) {
        throw 'Timed out waiting for arena battle results'
    }
    Stop-ArenaGame $gameA
    Stop-ArenaGame $gameB
    if (!$relayProc.WaitForExit(10000) -or $relayProc.ExitCode -ne 0) { throw "SchedulerRelay exited with $($relayProc.ExitCode)" }

    $resA = Get-Content -LiteralPath $gameA.resultPath -Raw | ConvertFrom-Json
    $resB = Get-Content -LiteralPath $gameB.resultPath -Raw | ConvertFrom-Json
    if ($resA.status -ne 'passed') { throw "Arena Game A failed: $($resA.failure)" }
    if ($resB.status -ne 'passed') { throw "Arena Game B failed: $($resB.failure)" }
    if (($resA.completedHashes -join ',') -cne ($resB.completedHashes -join ',')) { throw 'Arena peer hashes diverged' }

    foreach ($stage in @('initial', 'final')) {
        $srcA = Join-Path $gameA.runtime "mq-arena-$stage.png"
        if (Test-Path -LiteralPath $srcA) { Copy-Item -LiteralPath $srcA -Destination (Join-Path $repo "dist/mq-arena-A-$stage.png") -Force }
        $srcB = Join-Path $gameB.runtime "mq-arena-$stage.png"
        if (Test-Path -LiteralPath $srcB) { Copy-Item -LiteralPath $srcB -Destination (Join-Path $repo "dist/mq-arena-B-$stage.png") -Force }
    }
    Write-Host "Multi-Queue Arena TCP full battle PASSED (A & B won across $(@($resA.completedHashes).Count) matching boundaries)"

    if ($Mode -eq 'auto') {
        $replayGame = Start-ArenaGame -Player '' -Session $session -Token '' -RemoteHost '' -Port 0 -FastMode $true -ArenaMode 'auto' -ReplayPath $replayFrames
        $rDeadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
        while ([DateTime]::UtcNow -lt $rDeadline) {
            if (Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf) { break }
            if ($replayGame.process.HasExited -and !(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) { throw "Arena replay exited prematurely ($($replayGame.process.ExitCode))" }
            Start-Sleep -Milliseconds 250
        }
        if (!(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) { throw 'Timed out waiting for arena replay' }
        Stop-ArenaGame $replayGame
        $resReplay = Get-Content -LiteralPath $replayGame.resultPath -Raw | ConvertFrom-Json
        if ($resReplay.status -ne 'passed') { throw "Arena replay failed: $($resReplay.failure)" }
        if (($resReplay.completedHashes -join ',') -cne ($resA.completedHashes -join ',')) { throw 'Arena replay hashes diverged' }
        Write-Host 'Multi-Queue Arena 2x offline replay PASSED!'
    }
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    Stop-ArenaGame $gameA
    Stop-ArenaGame $gameB
    Stop-ArenaGame $replayGame
    if ($relayProc -and !$relayProc.HasExited) { try { Stop-Process -Id $relayProc.Id -Force; $null = $relayProc.WaitForExit(5000) } catch { } }
}

if ($Mode -eq 'auto') {
    $summary = [ordered]@{
        status = if ($passed) { 'passed' } else { 'failed' }
        scope = 'multi-queue-interactive-arena-auto'
        fixture = $Fixture
        session = $session
        artifactSha256 = $artifactHash
        runtimeSha256 = $runtimeHash
        failure = $failure
        committedBoundaries = if ($resA) { @($resA.completedHashes).Count } else { 0 }
        committedHashes = if ($resA) { $resA.completedHashes } else { @() }
        replayFile = $replayFrames
        replaySha256 = if ($passed -and (Test-Path -LiteralPath $replayFrames)) { (Get-FileHash -LiteralPath $replayFrames -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
        screenshots = @('dist/mq-arena-A-initial.png', 'dist/mq-arena-A-final.png', 'dist/mq-arena-B-initial.png', 'dist/mq-arena-B-final.png')
    }
    $dest = Join-Path $repo 'dist/multi-queue-arena-auto.json'
    $summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $dest -Encoding utf8
    if (!$passed) { throw "Multi-Queue Arena auto test FAILED: $failure (report: $dest)" }
    Write-Host "Multi-Queue Arena auto full-battle + 2x replay PASSED: $dest"
}
