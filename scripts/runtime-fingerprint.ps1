function Get-SpireRuntimeFingerprint {
    param([string]$GameJar, [string]$BaseModJar, [string]$ModTheSpireJar, [string]$ModJar, [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory')][string]$Fixture = 'basic')
    $hashes = @($GameJar, $BaseModJar, $ModTheSpireJar, $ModJar) | ForEach-Object {
        (Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes("spirecoop-runtime-v2`nfixture=$Fixture`n" + ($hashes -join "`n"))
        return [Convert]::ToHexString($sha.ComputeHash($bytes)).ToLowerInvariant()
    } finally { $sha.Dispose() }
}
