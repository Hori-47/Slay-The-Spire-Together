function Get-SpireRuntimeFingerprint {
    param([string]$GameJar, [string]$BaseModJar, [string]$ModTheSpireJar, [string]$ModJar, [ValidateSet('basic','generated','overflow','poison','poison-kill','targets','fallen','defeat','retarget','party3','party4','party4choice','starter','starter-victory','concurrent-choice','dual-choice','suspend-kill','party4-all-classes','multi-combat','general-combat','choice-screens','vanilla-bosses','vanilla-splits-rebirth','vanilla-act4-heart','arena-coop','coop-run','native-sync-v1','native-map-v1','native-rooms-v1','native-run-v1')][string]$Fixture = 'basic')
    $hashes = @($GameJar, $BaseModJar, $ModTheSpireJar, $ModJar) | ForEach-Object {
        (Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes("spirecoop-runtime-v2`nfixture=$Fixture`n" + ($hashes -join "`n"))
        return ([BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-', '').ToLowerInvariant())
    } finally { $sha.Dispose() }
}
