param(
    [string]$SettingsFile = '',
    [ValidateRange(10, 3600)][int]$TimeoutSeconds = 90,
    [switch]$FastMode,
    [int]$NetworkPort = 0,
    [ValidateSet('', 'A', 'B', 'C', 'D')][string]$NetworkPlayer = '',
    [string]$NetworkSession = '',
    [string]$NetworkToken = '',
    [string]$ReplayFile = '',
    [string]$NetworkContentHash = '',
    [switch]$SandboxAuto,
    [switch]$Interactive,
    [switch]$SandboxReplay,
    [string]$NetworkHost = '127.0.0.1',
    [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory')][string]$Fixture = 'basic'
)

$ErrorActionPreference = 'Stop'
if ($Interactive -and $Fixture -ne 'basic') { throw '扩展内容场景尚未开放手动入口' }
if (($SandboxAuto -or $SandboxReplay) -and $Fixture -notin @('basic','starter')) { throw '完整自动战斗仅支持 basic 和 starter 场景' }
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
if (!(Test-Path -LiteralPath $artifact -PathType Leaf)) { throw '请先执行 build.ps1。' }
if (!(Get-Command Start-Process).Parameters.ContainsKey('Environment')) {
    throw '隔离启动需要支持 Start-Process -Environment 的 PowerShell 7.4 或更新版本。'
}

$gameJar = Join-Path $settings.gameDir 'desktop-1.0.jar'
$gameJre = Join-Path $settings.gameDir 'jre'
foreach ($required in @($gameJar, (Join-Path $gameJre 'bin/java.exe'),
        $settings.modTheSpireJar, $settings.baseModJar)) {
    if (!(Test-Path -LiteralPath $required -PathType Leaf)) {
        throw "缺少测试依赖：$required"
    }
}
$workRoot = if ($settings.PSObject.Properties.Name -contains 'workDir') {
    [string]$settings.workDir
} else { Join-Path $repo 'work' }
if (![IO.Path]::IsPathRooted($workRoot)) { $workRoot = Join-Path $repo $workRoot }
$workRoot = [IO.Path]::GetFullPath($workRoot)
$runId = [Guid]::NewGuid().ToString('N')
$runtime = [IO.Path]::GetFullPath((Join-Path $workRoot "isolated-combat-$runId"))
$expectedPrefix = $workRoot.TrimEnd([IO.Path]::DirectorySeparatorChar,
    [IO.Path]::AltDirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
if (!$runtime.StartsWith($expectedPrefix, [StringComparison]::OrdinalIgnoreCase)) {
    throw '隔离测试目录没有位于指定的 workDir 中。'
}
if (Test-Path -LiteralPath $runtime) { throw "测试目录已存在，拒绝复用旧结果：$runtime" }

$mode = if ($FastMode.IsPresent) { 'fast' } else { 'normal' }
$fastValue = if ($FastMode.IsPresent) { 'true' } else { 'false' }
$artifactHash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
$resultPath = Join-Path $runtime "result-$runId.json"
$stdout = Join-Path $runtime "game-$runId.stdout.log"
$stderr = Join-Path $runtime "game-$runId.stderr.log"
$distReport = Join-Path $repo "dist/combat-test-$mode.json"
if ($NetworkPlayer) { $distReport = Join-Path $repo "dist/combat-network-$NetworkPlayer.json" }
if ($ReplayFile) { $distReport = Join-Path $repo 'dist/combat-replay.json' }
if ($SandboxReplay) { $distReport = Join-Path $repo 'dist/combat-replay-sandbox.json' }
if ($SandboxAuto -or $Interactive) { $distReport = Join-Path $repo "dist/sandbox-$NetworkPlayer.json" }
if ($Interactive) { $distReport = Join-Path $repo "dist/manual-sandbox-$NetworkPlayer.json" }
if ($Fixture -ne 'basic') { $distReport = $distReport.Replace('.json', "-$Fixture.json") }
$process = $null
$gameResult = $null
$passed = $false
$failure = $null
$cleanupFailure = $null
$exitCode = $null
$startedAt = [DateTime]::UtcNow
$processStarted = $false

New-Item -ItemType Directory -Path $runtime | Out-Null
try {
    foreach ($sub in @('mods', 'user', 'logs', 'appdata/local', 'appdata/roaming', 'temp')) {
        New-Item -ItemType Directory -Path (Join-Path $runtime $sub) | Out-Null
    }
    # Copy runtime dependencies only. Never copy user preferences, saves, or existing mods.
    Copy-Item -LiteralPath $gameJar -Destination (Join-Path $runtime 'desktop-1.0.jar')
    Copy-Item -LiteralPath $gameJre -Destination (Join-Path $runtime 'jre') -Recurse
    Copy-Item -LiteralPath $settings.modTheSpireJar -Destination (Join-Path $runtime 'ModTheSpire.jar')
    Copy-Item -LiteralPath $settings.baseModJar -Destination (Join-Path $runtime 'mods/BaseMod.jar')
    $copiedArtifact = Join-Path $runtime 'mods/SpireCoop.jar'
    Copy-Item -LiteralPath $artifact -Destination $copiedArtifact
    if ((Get-FileHash -LiteralPath $copiedArtifact -Algorithm SHA256).Hash.ToLowerInvariant() -cne $artifactHash) {
        throw '复制后的模组哈希与本次测试制品不符；可能在复制期间发生了重新构建。'
    }
    Set-Content -LiteralPath (Join-Path $runtime 'harness-marker.txt') -Value $runId -NoNewline -Encoding utf8
    . (Join-Path $PSScriptRoot 'runtime-fingerprint.ps1')
    $runtimeHash = Get-SpireRuntimeFingerprint -GameJar (Join-Path $runtime 'desktop-1.0.jar') `
        -BaseModJar (Join-Path $runtime 'mods/BaseMod.jar') -ModTheSpireJar (Join-Path $runtime 'ModTheSpire.jar') -ModJar $copiedArtifact -Fixture $Fixture
    if ($NetworkContentHash -and $runtimeHash -cne $NetworkContentHash) { throw '复制后的运行依赖指纹不一致' }

    $java = Join-Path $runtime 'jre/bin/java.exe'
    $argsList = @(
        '-Xmx1024m',
        ('-Duser.home="' + (Join-Path $runtime 'user') + '"'),
        ('-Djava.io.tmpdir="' + (Join-Path $runtime 'temp') + '"'),
        ('-Dspirecoop.logs="' + (Join-Path $runtime 'logs') + '"'),
        '-Dspirecoop.harness=vanilla-combat-v1',
        ('-Dspirecoop.fixture=' + $Fixture),
        ('-Dspirecoop.testRoot="' + $runtime + '"'),
        ('-Dspirecoop.runId=' + $runId),
        ('-Dspirecoop.fastMode=' + $fastValue),
        ('-Dspirecoop.artifactHash=' + $artifactHash),
        ('-Dspirecoop.runtimeHash=' + $runtimeHash),
        '-jar', 'ModTheSpire.jar', '--skip-launcher', '--skip-intro', '--mods', 'basemod,spirecoop'
    )
    if ($NetworkPlayer) {
        $parsedAddress = $null
        if (![Net.IPAddress]::TryParse($NetworkHost, [ref]$parsedAddress)) { throw '服务器地址必须为 IP 地址' }
        if ($NetworkPort -lt 1 -or $NetworkPort -gt 65535 -or $NetworkSession -notmatch '^[a-f0-9]{32}$' -or $NetworkToken -notmatch '^[a-f0-9]{32}$') { throw '非法网络测试参数' }
        $argsList = @("-Dspirecoop.networkPlayer=$NetworkPlayer", "-Dspirecoop.networkPort=$NetworkPort",
            "-Dspirecoop.networkSession=$NetworkSession", "-Dspirecoop.networkToken=$NetworkToken", "-Dspirecoop.remoteHost=$NetworkHost") + $argsList
    }
    if ($SandboxAuto -or $Interactive) {
        if (!$NetworkPlayer -or $ReplayFile) { throw '沙盒需要网络身份，不能同时回放' }
        $sandboxMode = if ($Interactive) { 'manual' } else { 'auto' }
        $argsList = @("-Dspirecoop.sandbox=$sandboxMode") + $argsList
    }
    $childEnvironment = @{
        USERPROFILE = (Join-Path $runtime 'user')
        LOCALAPPDATA = (Join-Path $runtime 'appdata/local')
        APPDATA = (Join-Path $runtime 'appdata/roaming')
        TEMP = (Join-Path $runtime 'temp')
        TMP = (Join-Path $runtime 'temp')
    }
    if ($ReplayFile) {
        if ($NetworkPlayer -or $NetworkSession -notmatch '^[a-f0-9]{32}$') { throw '回放会话参数非法' }
        $resolvedReplay = (Resolve-Path -LiteralPath $ReplayFile).Path
        $argsList = @('-Dspirecoop.replayFile="' + $resolvedReplay + '"', "-Dspirecoop.networkSession=$NetworkSession") + $argsList
        if ($SandboxReplay) { $argsList = @('-Dspirecoop.replayKind=sandbox') + $argsList }
    }
    $windowStyle = if ($Interactive) { 'Normal' } else { 'Hidden' }
    $process = Start-Process -FilePath $java -ArgumentList $argsList -WorkingDirectory $runtime `
        -Environment $childEnvironment -WindowStyle $windowStyle -PassThru `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $processStarted = $true
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        if (Test-Path -LiteralPath $resultPath -PathType Leaf) {
            # The harness writes this file atomically. Invalid JSON is a failure, not a pass.
            $gameResult = Get-Content -LiteralPath $resultPath -Raw | ConvertFrom-Json
            $names = @($gameResult.PSObject.Properties.Name)
            foreach ($requiredField in @('runId', 'artifactSha256', 'status', 'scope', 'checks', 'gameFrames')) {
                if ($names -notcontains $requiredField) { throw "测试结果缺少字段：$requiredField" }
            }
            if ([string]$gameResult.runId -cne $runId) { throw '测试结果 runId 与本次运行不符。' }
            if (![string]::Equals([string]$gameResult.artifactSha256, $artifactHash,
                    [StringComparison]::OrdinalIgnoreCase)) {
                throw '测试结果 artifactSha256 与本次制品不符。'
            }
            $expectedScope = if ($SandboxAuto -or $Interactive) { 'interactive-vanilla-sandbox' } else { 'controlled-vanilla-card-chain' }
            if ($SandboxReplay) { $expectedScope = 'recorded-vanilla-battle' }
            if ([string]$gameResult.scope -cne $expectedScope) {
                throw '测试结果 scope 不是预期的真实原版卡牌链测试。'
            }
            if (!$SandboxAuto -and !$Interactive -and !$SandboxReplay -and [string]$gameResult.fixture -cne $Fixture) { throw '实际测试场景不匹配' }
            if ([string]$gameResult.status -cne 'passed') {
                throw "游戏内测试报告失败：$($gameResult.status)"
            }
            if ($null -eq $gameResult.checks -or @($gameResult.checks).Count -eq 0 `
                    -or [long]$gameResult.gameFrames -le 0) {
                throw '测试报告没有实际检查项目或游戏更新帧，拒绝视为通过。'
            }
            $passed = $true
            if ($SandboxAuto -or $Interactive) {
                foreach ($stage in @('initial', 'final')) {
                    $imageSuffix = if ($Fixture -eq 'basic') { '' } else { "-$Fixture" }
                    Copy-Item -LiteralPath (Join-Path $runtime "arena-$stage.png") -Destination (Join-Path $repo "dist/sandbox-$NetworkPlayer-$stage$imageSuffix.png") -Force
                }
            }
            break
        }
        $process.Refresh()
        if ($process.HasExited) {
            # Do not miss a result atomically committed between our file check and process exit.
            if (Test-Path -LiteralPath $resultPath -PathType Leaf) { continue }
            $exitCode = $process.ExitCode
            throw "游戏进程在写入本次完整结果前退出，exitCode=$exitCode。"
        }
        Start-Sleep -Milliseconds 250
    }
    if (!$passed) { throw "游戏内测试在 $TimeoutSeconds 秒内未生成本次完整结果。" }
} catch {
    $failure = $_.Exception.Message
    $passed = $false
} finally {
    if ($process) {
        try {
            $process.Refresh()
            if (!$process.HasExited) {
                # Terminate only the exact process started by this invocation.
                Stop-Process -Id $process.Id -ErrorAction Stop
                if (!$process.WaitForExit(5000)) { throw '测试进程在停止请求后未及时退出。' }
            } else {
                $exitCode = $process.ExitCode
            }
        } catch {
            $cleanupFailure = $_.Exception.Message
            $passed = $false
            if (!$failure) { $failure = "测试进程清理失败：$cleanupFailure" }
        }
    }
}

# Preserve the harness's detailed fields and assertions in both success and failure reports.
# The untouched, per-run harness JSON remains in the isolated runtime for inspection.
$report = [ordered]@{}
if ($null -ne $gameResult) {
    foreach ($property in $gameResult.PSObject.Properties) { $report[$property.Name] = $property.Value }
}
if (!$report.Contains('checks')) { $report['checks'] = @() }
if (!$report.Contains('gameFrames')) { $report['gameFrames'] = 0 }
$report['runId'] = $runId
$report['artifactSha256'] = $artifactHash
$report['fixture'] = $Fixture
$report['status'] = if ($passed) { 'passed' } else { 'failed' }
$report['scope'] = if ($SandboxAuto -or $Interactive) { 'interactive-vanilla-sandbox' } else { 'controlled-vanilla-card-chain' }
if ($SandboxReplay) { $report['scope'] = 'recorded-vanilla-battle' }
$report['launcher'] = [ordered]@{
    startedAtUtc = $startedAt.ToString('o')
    finishedAtUtc = [DateTime]::UtcNow.ToString('o')
    requestedFastMode = $FastMode.IsPresent
    isolatedRuntime = $runtime
    processStarted = $processStarted
    processId = if ($process) { $process.Id } else { $null }
    observedExitCode = $exitCode
    timeoutSeconds = $TimeoutSeconds
    failure = $failure
    cleanupFailure = $cleanupFailure
    stdout = $stdout
    stderr = $stderr
    harnessResult = $resultPath
    resultIdentityValidated = $passed
    multiplayerCombatVerified = $false
}
$reportText = $report | ConvertTo-Json -Depth 30
Set-Content -LiteralPath (Join-Path $runtime "launcher-result-$runId.json") -Value $reportText -Encoding utf8
Set-Content -LiteralPath $distReport -Value $reportText -Encoding utf8
if (!$passed) {
    throw "隔离原版卡牌链测试失败：$failure 报告：$distReport 日志目录：$runtime"
}
Write-Host "隔离原版卡牌链测试通过（$mode）：$distReport"
Write-Host '本次结果仅证明受控场景下的真实原版结算；不代表多人战斗已完成。'
