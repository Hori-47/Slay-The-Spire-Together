param([Parameter(Mandatory)][string]$InviteFile, [string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if ((Get-Item -LiteralPath $InviteFile).Length -gt 4096) { throw '邀请文件过大' }
$invite = Get-Content -LiteralPath $InviteFile -Raw | ConvertFrom-Json
$address = $null
if ($invite.schema -ne 1 -or ![Net.IPAddress]::TryParse([string]$invite.host,[ref]$address) `
        -or $address.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork `
        -or $invite.port -lt 1 -or $invite.port -gt 65535 `
        -or $invite.session -notmatch '^[a-f0-9]{32}$' -or $invite.token -notmatch '^[a-f0-9]{32}$' `
        -or $invite.runtimeSha256 -notmatch '^[a-f0-9]{64}$' -or $invite.artifactSha256 -notmatch '^[a-f0-9]{64}$') { throw '邀请文件字段非法' }
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if ((Get-FileHash -LiteralPath (Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar') -Algorithm SHA256).Hash.ToLowerInvariant() -cne $invite.artifactSha256) { throw '模组版本与房主不同' }
& (Join-Path $PSScriptRoot 'combat-test.ps1') -SettingsFile $SettingsFile -TimeoutSeconds 1800 -Interactive `
    -NetworkPlayer B -NetworkHost $invite.host -NetworkPort $invite.port -NetworkSession $invite.session `
    -NetworkToken $invite.token -NetworkContentHash $invite.runtimeSha256
