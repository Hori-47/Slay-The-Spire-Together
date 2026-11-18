function Get-SpireRuntimeFingerprint {
    param([string]$GameJar, [string]$BaseModJar, [string]$ModTheSpireJar, [string]$ModJar)
    $hashes = @($GameJar, $BaseModJar, $ModTheSpireJar, $ModJar) | ForEach-Object {
        (Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes("spirecoop-runtime-v1`n" + ($hashes -join "`n"))
        return [Convert]::ToHexString($sha.ComputeHash($bytes)).ToLowerInvariant()
    } finally { $sha.Dispose() }
}
