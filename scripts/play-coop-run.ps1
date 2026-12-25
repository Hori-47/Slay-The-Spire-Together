param(
    [ValidateSet('auto', 'local', 'host', 'join')][string]$Mode = 'local',
    [string]$Address = '127.0.0.1',
    [string]$InviteFile = '',
    [long]$Seed = 20261225,
    [string]$SettingsFile = '',
    [ValidateRange(60, 3600)][int]$TimeoutSeconds = 300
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

$Fixture = 'coop-run'
$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$fpCode = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'runtime-fingerprint.ps1'), [Text.Encoding]::UTF8)
. ([scriptblock]::Create($fpCode))
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar $gameJar -BaseModJar $settings.baseModJar `
    -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture $Fixture

function Start-RunGame {
    param(
        [string]$Player,
        [string]$Session,
        [string]$Token,
        [string]$RemoteHost,
        [int]$Port,
        [bool]$FastMode,
        [string]$RunMode,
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
        ('-Dspirecoop.coopRun=' + $RunMode),
        '-Dspirecoop.roster=A,B',
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $(if ($FastMode) { 'true' } else { 'false' })),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        ('-Dspirecoop.networkSession=' + $Session)
    )
    if ($ReplayPath) {
        $argsList += ('-Dspirecoop.replayFile="' + $ReplayPath + '"')
    } else {
        $argsList += @(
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
    $psi.CreateNoWindow = ($RunMode -ne 'manual')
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

function Stop-RunGame($handle) {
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
    $gameB = Start-RunGame -Player 'B' -Session $invite.session -Token $invite.token -RemoteHost $invite.address `
        -Port ([int]$invite.port) -FastMode $true -RunMode 'manual' -ReplayPath ''
    Write-Host "Joined Co-op Run host $($invite.address):$($invite.port) as Player B."
    $gameB.process.WaitForExit()
    Stop-RunGame $gameB
    return
}

$session = [Guid]::NewGuid().ToString('N')
$token = [Guid]::NewGuid().ToString('N')
$runDir = Join-Path $workRoot "coop-run-$Mode-$session"
New-Item -ItemType Directory -Path $runDir | Out-Null
$portFile = Join-Path $runDir 'port.txt'
$relayOut = Join-Path $runDir 'relay.stdout.log'
$relayErr = Join-Path $runDir 'relay.stderr.log'
$replayFrames = Join-Path $runDir 'run-replay.frames'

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
        'io.spirecoop.transport.RunRelay', ('"' + $portFile + '"'), $session, $token, $runtimeHash, "$Seed", 'A,B')
    $relayProc = Start-Process -FilePath $javaExe -ArgumentList $relayArgs -WorkingDirectory $runDir `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $relayOut -RedirectStandardError $relayErr
    $null = $relayProc.Handle
    $portDeadline = [DateTime]::UtcNow.AddSeconds(15)
    while (!(Test-Path -LiteralPath $portFile) -or (Get-Item -LiteralPath $portFile).Length -eq 0) {
        if ($relayProc.HasExited -or [DateTime]::UtcNow -ge $portDeadline) { throw 'RunRelay failed to start' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw).Trim()
    Write-Host "RunRelay listening on ${bindAddr}:${port} (mode=$Mode, seed=$Seed)"

    if ($Mode -eq 'host') {
        $invitePath = Join-Path $repo 'dist/coop-run-lan-invite.json'
        @{ address = $Address; port = $port; session = $session; token = $token; runtimeSha256 = $runtimeHash; seed = $Seed } |
            ConvertTo-Json | Set-Content -LiteralPath $invitePath -Encoding utf8
        Write-Host "Co-op Run LAN invite written to $invitePath"
        $gameA = Start-RunGame -Player 'A' -Session $session -Token $token -RemoteHost $Address -Port $port -FastMode $false -RunMode 'manual' -ReplayPath ''
        $gameA.process.WaitForExit()
        return
    }

    $runMode = if ($Mode -eq 'auto') { 'auto' } else { 'manual' }
    $gameA = Start-RunGame -Player 'A' -Session $session -Token $token -RemoteHost '127.0.0.1' -Port $port -FastMode $false -RunMode $runMode -ReplayPath ''
    Start-Sleep -Seconds 2
    $gameB = Start-RunGame -Player 'B' -Session $session -Token $token -RemoteHost '127.0.0.1' -Port $port -FastMode $true -RunMode $runMode -ReplayPath ''

    if ($Mode -eq 'local') {
        Write-Host "Launched two interactive Co-op Run windows (A & B). Use Alt+Tab to switch."
        $TimeoutSeconds = 3600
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
        throw 'Timed out waiting for Co-op Run results'
    }
    Stop-RunGame $gameA
    Stop-RunGame $gameB
    if (!$relayProc.WaitForExit(10000) -or $relayProc.ExitCode -ne 0) { throw "RunRelay exited with $($relayProc.ExitCode)" }

    $resA = Get-Content -LiteralPath $gameA.resultPath -Raw | ConvertFrom-Json
    $resB = Get-Content -LiteralPath $gameB.resultPath -Raw | ConvertFrom-Json
    if ($resA.status -ne 'passed') { throw "Co-op Run Game A failed: $($resA.failure)" }
    if ($resB.status -ne 'passed') { throw "Co-op Run Game B failed: $($resB.failure)" }
    if (($resA.completedHashes -join ',') -cne ($resB.completedHashes -join ',')) { throw 'Co-op Run peer hashes diverged' }

    foreach ($img in @('coop-run-map.png', 'coop-run-floor4-combat.png', 'coop-run-final.png')) {
        $src = Join-Path $gameA.runtime $img
        if (Test-Path -LiteralPath $src) { Copy-Item -LiteralPath $src -Destination (Join-Path $repo "dist/$img") -Force }
    }
    Write-Host "5-Floor Co-op Run TCP PASSED (Floor $($resA.finalFloor), $($resA.combatsCompleted) combats, $(@($resA.completedHashes).Count) matching run+combat hashes)"

    if ($Mode -eq 'auto') {
        $replayGame = Start-RunGame -Player 'A' -Session $session -Token '' -RemoteHost '' -Port 0 -FastMode $true -RunMode 'replay' -ReplayPath $replayFrames
        $rDeadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
        while ([DateTime]::UtcNow -lt $rDeadline) {
            if (Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf) { break }
            if ($replayGame.process.HasExited -and !(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) { throw "Run replay exited prematurely ($($replayGame.process.ExitCode))" }
            Start-Sleep -Milliseconds 250
        }
        if (!(Test-Path -LiteralPath $replayGame.resultPath -PathType Leaf)) { throw 'Timed out waiting for unified run replay' }
        Stop-RunGame $replayGame
        $resReplay = Get-Content -LiteralPath $replayGame.resultPath -Raw | ConvertFrom-Json
        if ($resReplay.status -ne 'passed') { throw "Unified run replay failed: $($resReplay.failure)" }
        if (($resReplay.completedHashes -join ',') -cne ($resA.completedHashes -join ',')) { throw 'Unified run replay hashes diverged' }
        Write-Host 'Unified 5-Floor Co-op Run 2x offline replay PASSED!'
    }
    $passed = $true
} catch {
    $failure = $_.Exception.Message
} finally {
    Stop-RunGame $gameA
    Stop-RunGame $gameB
    Stop-RunGame $replayGame
    if ($relayProc -and !$relayProc.HasExited) { try { Stop-Process -Id $relayProc.Id -Force; $null = $relayProc.WaitForExit(5000) } catch { } }
}

if ($Mode -eq 'auto') {
    $summary = [ordered]@{
        status = if ($passed) { 'passed' } else { 'failed' }
        scope = 'coop-multi-floor-run-auto'
        session = $session
        seed = $Seed
        artifactSha256 = $artifactHash
        runtimeSha256 = $runtimeHash
        failure = $failure
        finalPhase = if ($resA) { $resA.finalPhase } else { 'NONE' }
        finalFloor = if ($resA) { $resA.finalFloor } else { 0 }
        combatsCompleted = if ($resA) { $resA.combatsCompleted } else { 0 }
        playerADeckSize = if ($resA) { $resA.playerADeckSize } else { 0 }
        playerABashUpgrades = if ($resA) { $resA.playerABashUpgrades } else { 0 }
        playerARelics = if ($resA) { $resA.playerARelics } else { @() }
        playerBDeckSize = if ($resA) { $resA.playerBDeckSize } else { 0 }
        playerBRelics = if ($resA) { $resA.playerBRelics } else { @() }
        committedBoundaries = if ($resA) { @($resA.completedHashes).Count } else { 0 }
        committedHashes = if ($resA) { $resA.completedHashes } else { @() }
        replayChecks = if ($resReplay) { $resReplay.checks } else { @() }
        replayFile = $replayFrames
        replaySha256 = if ($passed -and (Test-Path -LiteralPath $replayFrames)) { (Get-FileHash -LiteralPath $replayFrames -Algorithm SHA256).Hash.ToLowerInvariant() } else { $null }
        screenshots = @('dist/coop-run-map.png', 'dist/coop-run-floor4-combat.png', 'dist/coop-run-final.png')
    }
    $dest = Join-Path $repo 'dist/coop-run-auto.json'
    $summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $dest -Encoding utf8
    if (!$passed) { throw "5-Floor Co-op Run auto test FAILED: $failure (report: $dest)" }
    Write-Host "5-Floor Co-op Run + 2x unified offline replay PASSED: $dest"
}
