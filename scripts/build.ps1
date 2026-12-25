param(
    [switch]$CoreOnly,
    [switch]$SkipTests,
    [string]$SettingsFile = '',
    [string]$JavaHome = '',
    [string]$EcjJar = ''
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$RepoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $RepoRoot 'local.settings.json' }
$settings = @{}
if (Test-Path -LiteralPath $SettingsFile) {
    $parsed = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
    foreach ($property in $parsed.PSObject.Properties) { $settings[$property.Name] = [string]$property.Value }
}
if (!$JavaHome -and $settings.ContainsKey('javaHome')) { $JavaHome = $settings['javaHome'] }
if (!$JavaHome -and $env:JAVA_HOME) { $JavaHome = $env:JAVA_HOME }
$javaCommand = Get-Command java -ErrorAction SilentlyContinue
$JavaExe = if ($JavaHome) { Join-Path $JavaHome 'bin/java.exe' } elseif ($javaCommand) { $javaCommand.Source } else { '' }
$JavacExe = if ($JavaHome) { Join-Path $JavaHome 'bin/javac.exe' } else { '' }
if (!$EcjJar -and $settings.ContainsKey('ecjJar')) { $EcjJar = $settings['ecjJar'] }
if (!$JavaExe -or !(Test-Path -LiteralPath $JavaExe)) { throw '找不到 Java。请配置 local.settings.json 的 javaHome。' }
if ((!$JavacExe -or !(Test-Path -LiteralPath $JavacExe)) -and (!$EcjJar -or !(Test-Path -LiteralPath $EcjJar))) {
    throw '需要 JDK 编译器，或 Java 8 + ecjJar。请参照 local.settings.example.json 配置。'
}
$workRoot = if ($settings.ContainsKey('workDir')) { $settings['workDir'] } else { Join-Path $RepoRoot 'work' }
$buildDir = Join-Path $workRoot ('build-' + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss') + '-' + [Guid]::NewGuid().ToString('N').Substring(0, 6))
$classes = Join-Path $buildDir 'classes'
$testClasses = Join-Path $buildDir 'test-classes'
New-Item -ItemType Directory -Force -Path $classes,$testClasses | Out-Null

function Compile-Java([string[]]$Sources, [string]$Destination, [string]$Classpath) {
    if ($Sources.Count -eq 0) { return }
    $list = Join-Path $buildDir ('sources-' + [Guid]::NewGuid().ToString('N') + '.txt')
    # javac argument files need quoted paths and forward slashes on Windows.
    $lines = $Sources | ForEach-Object { '"' + $_.Replace('\','/') + '"' }
    [IO.File]::WriteAllLines($list, [string[]]$lines, [Text.UTF8Encoding]::new($false))
    $compilerArgs = @('-encoding','UTF-8','-proc:none','-source','8','-target','8','-d',$Destination)
    if ($Classpath) { $compilerArgs += @('-classpath', $Classpath) }
    $compilerArgs += ('@' + $list)
    if ($JavacExe -and (Test-Path -LiteralPath $JavacExe)) {
        & $JavacExe @compilerArgs
    } else {
        & $JavaExe '-jar' $EcjJar @compilerArgs
    }
    if ($LASTEXITCODE -ne 0) { throw "Java 编译失败：$LASTEXITCODE" }
}

$mainSources = @()
$tests = @()
foreach ($module in @('core','transport')) {
    $mainPath = Join-Path $RepoRoot "$module/src/main/java"
    $testPath = Join-Path $RepoRoot "$module/src/test/java"
    if (Test-Path -LiteralPath $mainPath) { $mainSources += @(Get-ChildItem -LiteralPath $mainPath -Recurse -Filter '*.java' | ForEach-Object FullName) }
    if (Test-Path -LiteralPath $testPath) { $tests += @(Get-ChildItem -LiteralPath $testPath -Recurse -Filter '*.java' | ForEach-Object FullName) }
}
Compile-Java $mainSources $classes ''
$testResults = @()
if (!$SkipTests) {
    Compile-Java $tests $testClasses $classes
    foreach ($test in @('io.spirecoop.core.CoreSelfTest','io.spirecoop.core.PlayerActionQueuesSelfTest','io.spirecoop.core.PlayerQueueDriverSelfTest','io.spirecoop.core.CoopRunSelfTest','io.spirecoop.core.CombatStateSyncSelfTest','io.spirecoop.transport.SchedulerSocketSelfTest','io.spirecoop.transport.SchedulerRelaySelfTest','io.spirecoop.transport.RunRelaySelfTest','io.spirecoop.transport.NativeRunRelaySelfTest','io.spirecoop.transport.LoopbackSelfTest','io.spirecoop.transport.CombatRelaySelfTest','io.spirecoop.transport.SocketFramesSelfTest')) {
        $testFile = Join-Path $testClasses ($test.Replace('.','/') + '.class')
        if (!(Test-Path -LiteralPath $testFile)) { throw "缺少必需测试：$test" }
        & $JavaExe '-cp' ($classes + ';' + $testClasses) $test
        if ($LASTEXITCODE -ne 0) { throw "测试失败：$test" }
        $testResults += @{name=$test; status='passed'}
    }
}
$dependencies = @()
if (!$CoreOnly) {
    foreach ($key in @('gameDir','modTheSpireJar','baseModJar')) {
        if (!$settings.ContainsKey($key)) { throw "local.settings.json 缺少 $key" }
    }
    $dependencies = @((Join-Path $settings['gameDir'] 'desktop-1.0.jar'), $settings['modTheSpireJar'], $settings['baseModJar'])
    foreach ($dependency in $dependencies) {
        if (!(Test-Path -LiteralPath $dependency)) { throw "缺少本地编译依赖：$dependency" }
    }
    $modSources = @(Get-ChildItem -LiteralPath (Join-Path $RepoRoot 'mod/src/main/java') -Recurse -Filter '*.java' | ForEach-Object FullName)
    Compile-Java $modSources $classes (($dependencies + @($classes)) -join ';')
    if (!$SkipTests) {
        $apiSources = @(Get-ChildItem -LiteralPath (Join-Path $RepoRoot 'mod/src/test/java') -Recurse -Filter '*.java' | ForEach-Object FullName)
        Compile-Java $apiSources $testClasses (($dependencies + @($classes)) -join ';')
        & $JavaExe '-cp' (($dependencies + @($classes,$testClasses)) -join ';') 'io.spirecoop.mod.GameApiSelfTest'
        if ($LASTEXITCODE -ne 0) { throw '本地游戏 API 元数据检查失败。' }
        $testResults += @{name='io.spirecoop.mod.GameApiSelfTest'; status='passed'; scope='metadata only, no game launch'}
    }
    $resources = Join-Path $RepoRoot 'mod/src/main/resources'
    Get-ChildItem -LiteralPath $resources -Force | Copy-Item -Destination $classes -Recurse -Force
    $dist = Join-Path $RepoRoot 'dist'
    New-Item -ItemType Directory -Force -Path $dist | Out-Null
    $artifact = Join-Path $dist 'SpireCoop-0.1.0-dev.jar'
    $stagingJar = Join-Path $buildDir 'SpireCoop-0.1.0-dev.jar'
    # JAR is a ZIP. This path also works with the local ECJ fallback, without a jar executable.
    Add-Type -AssemblyName System.IO.Compression
    $stream = [IO.File]::Create($stagingJar)
    $zip = [IO.Compression.ZipArchive]::new($stream, [IO.Compression.ZipArchiveMode]::Create)
    try {
        Get-ChildItem -LiteralPath $classes -Recurse -File | Sort-Object FullName | ForEach-Object {
            $relative = $_.FullName.Substring($classes.Length + 1).Replace('\','/')
            $entry = $zip.CreateEntry($relative, [IO.Compression.CompressionLevel]::Optimal)
            $entry.LastWriteTime = [DateTimeOffset]::new(2020, 1, 1, 0, 0, 0, [TimeSpan]::Zero)
            $target = $entry.Open()
            $source = [IO.File]::OpenRead($_.FullName)
            try { $source.CopyTo($target) } finally { $source.Dispose(); $target.Dispose() }
        }
    } finally { $zip.Dispose(); $stream.Dispose() }
    Copy-Item -LiteralPath $stagingJar -Destination $artifact -Force
    $dependencyReport = @($dependencies | ForEach-Object { @{name=[IO.Path]::GetFileName($_); sha256=(Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash.ToLowerInvariant()} })
    $report = @{
        artifact=[IO.Path]::GetFileName($artifact)
        artifactSha256=(Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
        builtAtUtc=[DateTime]::UtcNow.ToString('o')
        javaTarget='8'
        tests=$testResults
        testsSkipped=[bool]$SkipTests
        dependencies=$dependencyReport
        gameRuntimeTested=$false
        multiplayerCombatImplemented=$false
        controlledCombatPrototypeImplemented=$true
        fullCooperativeRunImplemented=$false
    }
    $report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $dist 'build-report.json') -Encoding utf8
    Write-Host "已生成诊断开发版：$artifact"
    Write-Host '此构建仅支持隔离战斗原型，尚不能合作跑塔。'
} else {
    Write-Host "同步核心构建完成：$classes"
}
Write-Host "本轮构建目录：$buildDir"
