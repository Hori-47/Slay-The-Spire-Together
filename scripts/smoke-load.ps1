param([string]$SettingsFile = '', [ValidateRange(10,120)][int]$TimeoutSeconds = 60)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
if (!(Test-Path -LiteralPath $artifact)) { throw '请先执行 build.ps1。' }
if (!(Get-Command Start-Process).Parameters.ContainsKey('Environment')) {
    throw '隔离启动需要支持 Start-Process -Environment 的 PowerShell 7.4 或更新版本。'
}
$workRoot = if ($settings.PSObject.Properties.Name -contains 'workDir') { $settings.workDir } else { Join-Path $repo 'work' }
$runtime = Join-Path $workRoot 'isolated-runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
foreach ($sub in @('mods','user','logs','appdata/local','appdata/roaming','temp')) {
    New-Item -ItemType Directory -Force -Path (Join-Path $runtime $sub) | Out-Null
}
# Work copy only. Original game, preferences and saves are not installation targets.
$gameJar = Join-Path $settings.gameDir 'desktop-1.0.jar'
$localJar = Join-Path $runtime 'desktop-1.0.jar'
if (!(Test-Path -LiteralPath $localJar) -or (Get-FileHash -LiteralPath $localJar).Hash -ne (Get-FileHash -LiteralPath $gameJar).Hash) {
    Copy-Item -LiteralPath $gameJar -Destination $localJar -Force
}
$java = Join-Path $runtime 'jre/bin/java.exe'
if (!(Test-Path -LiteralPath $java)) {
    Copy-Item -LiteralPath (Join-Path $settings.gameDir 'jre') -Destination (Join-Path $runtime 'jre') -Recurse
}
Copy-Item -LiteralPath $settings.modTheSpireJar -Destination (Join-Path $runtime 'ModTheSpire.jar') -Force
Copy-Item -LiteralPath $settings.baseModJar -Destination (Join-Path $runtime 'mods/BaseMod.jar') -Force
Copy-Item -LiteralPath $artifact -Destination (Join-Path $runtime 'mods/SpireCoop.jar') -Force
$stamp = [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss') + '-' + [Guid]::NewGuid().ToString('N').Substring(0,6)
$stdout = Join-Path $runtime ("load-$stamp.stdout.log")
$stderr = Join-Path $runtime ("load-$stamp.stderr.log")
$argsList = @('-Xmx1024m',('-Duser.home="'+(Join-Path $runtime 'user')+'"'),
    ('-Djava.io.tmpdir="'+(Join-Path $runtime 'temp')+'"'),
    ('-Dspirecoop.logs="'+(Join-Path $runtime 'logs')+'"'),
    '-jar','ModTheSpire.jar','--skip-launcher','--skip-intro','--mods','basemod,spirecoop')
$childEnvironment = @{
    LOCALAPPDATA=(Join-Path $runtime 'appdata/local')
    APPDATA=(Join-Path $runtime 'appdata/roaming')
    TEMP=(Join-Path $runtime 'temp')
    TMP=(Join-Path $runtime 'temp')
}
$process = $null
$passed = $false
try {
    $process = Start-Process -FilePath $java -ArgumentList $argsList -WorkingDirectory $runtime `
        -Environment $childEnvironment -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        $text = if (Test-Path -LiteralPath $stdout) { Get-Content -LiteralPath $stdout -Raw } else { '' }
        if ($text -and $text.Contains('Spire Coop development diagnostics loaded.')) {
            $passed = $true
            break
        }
        $process.Refresh()
        if ($process.HasExited) { break }
        Start-Sleep -Milliseconds 500
    }
} finally {
    if ($process) {
        $process.Refresh()
        if (!$process.HasExited) {
            Stop-Process -Id $process.Id
            $null = $process.WaitForExit(5000)
        }
    }
}
$errors = if (Test-Path -LiteralPath $stderr) { Get-Content -LiteralPath $stderr -Raw } else { '' }
$unexpected = [bool]($errors -and ($errors.Contains('AccessDeniedException') -or $errors.Contains('Exception in thread')))
$report = @{
    testedAtUtc=[DateTime]::UtcNow.ToString('o')
    artifactSha256=(Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
    postInitializeReached=$passed
    unexpectedStartupError=$unexpected
    isolatedWorkCopy=$true
    hotkeysAndRenderingVerified=$false
    multiplayerCombatImplemented=$false
    scope='Loader + actual game startup to BaseMod PostInitialize; no battle or UI input test'
}
$report | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $repo 'dist/smoke-test-report.json') -Encoding utf8
if (!$passed -or $unexpected) { throw "隔离加载验证未通过，请查看 $stdout 和 $stderr" }
Write-Host '隔离游戏副本已执行到本模组 PostInitialize；测试进程已关闭。'
Write-Host '此检查不包含 F8/F9 操作、画面或多人战斗验证。'
