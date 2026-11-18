param([Parameter(Mandatory)][string]$Address, [string]$SettingsFile = '', [string]$InviteFile = '')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$ip = $null
if (![Net.IPAddress]::TryParse($Address, [ref]$ip) -or $ip.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) { throw 'Address 需要填写本机局域网 IPv4 地址' }
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
if (!$InviteFile) { $InviteFile = Join-Path $repo 'dist/lan-invite.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$artifact = Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar'
. (Join-Path $PSScriptRoot 'runtime-fingerprint.ps1')
$runtimeHash = Get-SpireRuntimeFingerprint -GameJar (Join-Path $settings.gameDir 'desktop-1.0.jar') -BaseModJar $settings.baseModJar -ModTheSpireJar $settings.modTheSpireJar -ModJar $artifact
$session = [Guid]::NewGuid().ToString('N'); $token = [Guid]::NewGuid().ToString('N')
$run = Join-Path $settings.workDir "lan-$session"
New-Item -ItemType Directory -Path $run | Out-Null
$portFile = Join-Path $run 'port.txt'
$relay = $null
try {
    $arguments = @("-Dspirecoop.bindAddress=$Address", '-cp', ('"' + $artifact + '"'), 'io.spirecoop.transport.CombatRelay',
        ('"' + $portFile + '"'), $session, $token, $runtimeHash, 'sandbox')
    $relay = Start-Process -FilePath (Join-Path $settings.gameDir 'jre/bin/java.exe') -ArgumentList $arguments `
        -WorkingDirectory $run -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $run 'relay.stdout.log') -RedirectStandardError (Join-Path $run 'relay.stderr.log')
    $deadline = [DateTime]::UtcNow.AddSeconds(10)
    while (!(Test-Path -LiteralPath $portFile)) {
        if ($relay.HasExited -or [DateTime]::UtcNow -gt $deadline) { throw '房间启动失败，请查看 relay.stderr.log' }
        Start-Sleep -Milliseconds 100
    }
    $port = [int](Get-Content -LiteralPath $portFile -Raw)
    [ordered]@{schema=1; host=$Address; port=$port; session=$session; token=$token; runtimeSha256=$runtimeHash;
        artifactSha256=(Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()} |
        ConvertTo-Json | Set-Content -LiteralPath $InviteFile -Encoding utf8
    Write-Host "局域网测试房间：${Address}:$port；邀请文件：$InviteFile"
    Write-Host '请让队友使用相同版本模组和依赖，在另一台电脑运行 join-lan.ps1。当前为限定战斗原型。'
    & (Join-Path $PSScriptRoot 'combat-test.ps1') -SettingsFile $SettingsFile -TimeoutSeconds 1800 -Interactive `
        -NetworkPlayer A -NetworkHost $Address -NetworkPort $port -NetworkSession $session -NetworkToken $token -NetworkContentHash $runtimeHash
} finally {
    if ($relay -and !$relay.HasExited) { Stop-Process -Id $relay.Id; $relay.WaitForExit(5000) | Out-Null }
}
