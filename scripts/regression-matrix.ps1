param(
    [string]$SettingsFile = '',
    [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory')]
    [string[]]$Fixtures = @('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory'),
    [switch]$IncludeFullBattle,
    [switch]$ReusePassed
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
. (Join-Path $PSScriptRoot 'runtime-fingerprint.ps1')
$results = @()
$failure = $null

function Read-VerifiedPair([string]$NetworkPath, [string]$ReplayPath, [string]$Fixture) {
    if (!(Test-Path -LiteralPath $NetworkPath) -or !(Test-Path -LiteralPath $ReplayPath)) { return $null }
    try {
        $network = Get-Content -LiteralPath $NetworkPath -Raw | ConvertFrom-Json
        $replay = Get-Content -LiteralPath $ReplayPath -Raw | ConvertFrom-Json
        $fingerprint = Get-SpireRuntimeFingerprint -GameJar (Join-Path $settings.gameDir 'desktop-1.0.jar') `
            -BaseModJar $settings.baseModJar -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact -Fixture $Fixture
        if ($network.status -ne 'passed' -or $replay.status -ne 'passed' `
                -or $network.artifactSha256 -cne $artifactHash -or $replay.artifactSha256 -cne $artifactHash `
                -or $network.fixture -cne $Fixture -or $replay.fixture -cne $Fixture `
                -or $network.runtimeSha256 -cne $fingerprint -or $replay.runtimeSha256 -cne $fingerprint `
                -or !$replay.launcher.resultIdentityValidated `
                -or @($network.completedHashes).Count -eq 0 `
                -or ($network.completedHashes -join ',') -cne ($replay.completedHashes -join ',') `
                -or (Get-FileHash -LiteralPath $network.replayFile -Algorithm SHA256).Hash.ToLowerInvariant() -cne $network.replaySha256) { return $null }
        foreach ($peerId in $network.peerReports) {
            if ($peerId -notmatch '^[a-f0-9]{32}$') { return $null }
            for ($i=0; $i -lt @($network.completedHashes).Count; $i++) {
                $statePath = Join-Path $settings.workDir ("isolated-combat-$peerId/trace-states/{0:D6}.bin" -f ($i+1))
                if ((Get-FileHash -LiteralPath $statePath -Algorithm SHA256).Hash.ToLowerInvariant() -cne $network.completedHashes[$i]) { return $null }
            }
        }
        return $network
    } catch { return $null }
}

try {
    $cases = @($Fixtures | Select-Object -Unique)
    if ($IncludeFullBattle) { $cases += @('full-battle','starter-battle') }
    foreach ($case in $cases) {
        if ((Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant() -cne $artifactHash) { throw '测试期间制品改变' }
        $fullBattle = $case -in @('full-battle','starter-battle')
        $fixture = if ($case -eq 'starter-battle') { 'starter' } elseif ($fullBattle) { 'basic' } else { $case }
        $suffix = if ($fixture -eq 'basic') { '' } else { "-$fixture" }
        $networkPath = Join-Path $repo $(if ($fullBattle) { "dist/network-sandbox-test$suffix.json" } else { "dist/network-combat-test$suffix.json" })
        $replayPath = Join-Path $repo $(if ($fullBattle) { "dist/combat-replay-sandbox$suffix.json" } else { "dist/combat-replay$suffix.json" })
        $verified = if ($ReusePassed) { Read-VerifiedPair $networkPath $replayPath $fixture } else { $null }
        $reused = $null -ne $verified
        if (!$reused) {
            Write-Host "验证场景：$case"
            & (Join-Path $PSScriptRoot 'network-combat-test.ps1') -SettingsFile $SettingsFile -Fixture $fixture -SandboxAuto:$fullBattle
            & (Join-Path $PSScriptRoot 'replay-combat-test.ps1') -SettingsFile $SettingsFile -Fixture $fixture -Sandbox:$fullBattle
            $verified = Read-VerifiedPair $networkPath $replayPath $fixture
            if ($null -eq $verified) { throw "场景证据不完整或哈希不一致：$case" }
        }
        $results += [ordered]@{fixture=$case; status='passed'; reused=[bool]$reused; players=$verified.playerCount;
            actions=@($verified.completedHashes).Count; networkReport=$networkPath; replayReport=$replayPath;
            recording=$verified.replayFile; recordingSha256=$verified.replaySha256}
    }
} catch { $failure = $_.Exception.Message }
$summary = [ordered]@{status=$(if ($failure) { 'failed' } else { 'passed' }); artifactSha256=$artifactHash;
    completedAtUtc=[DateTime]::UtcNow.ToString('o'); cases=$results; failure=$failure;
    scope='isolated vanilla combat fixtures; no manual input, LAN or full-run verification'}
$summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $repo 'dist/regression-matrix.json') -Encoding utf8
if ($failure) { throw $failure }
Write-Host "回归完成：$($results.Count) 个场景，均绑定同一制品及录像哈希。"
