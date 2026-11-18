param([Parameter(Mandatory)][string]$Left, [string]$Right = '', [string]$SettingsFile = '')
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$SettingsFile) { $SettingsFile = Join-Path $repo 'local.settings.json' }
$settings = Get-Content -LiteralPath $SettingsFile -Raw | ConvertFrom-Json
$classpath = (Join-Path $repo 'dist/SpireCoop-0.1.0-dev.jar') + ';' + (Join-Path $settings.gameDir 'desktop-1.0.jar')
$arguments = @('-cp', $classpath, 'io.spirecoop.mod.StateTraceInspector', (Resolve-Path -LiteralPath $Left).Path)
if ($Right) { $arguments += (Resolve-Path -LiteralPath $Right).Path }
& (Join-Path $settings.gameDir 'jre/bin/java.exe') @arguments
if ($LASTEXITCODE -ne 0) { throw '状态记录格式错误或无法读取' }
