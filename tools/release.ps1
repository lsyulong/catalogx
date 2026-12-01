param(
    [Parameter(Mandatory)][ValidateSet('verify','health','start','stop','upgrade')][string]$Action,
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string]$EnvironmentFile,
    [string]$BackupArchive,
    [string]$BackupSha256,
    [string]$Python = 'python',
    [string]$HealthUrl = 'https://localhost/health/ready'
)
$ErrorActionPreference = 'Stop'
$releaseRoot = [IO.Path]::GetFullPath($Root)
$manifestPath = Join-Path $releaseRoot 'SHA256SUMS'
function Verify-Release {
    if (!(Test-Path -LiteralPath $manifestPath)) { throw 'Missing release checksum manifest' }
    $expectedFiles = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($line in Get-Content -LiteralPath $manifestPath) {
        if ($line -notmatch '^([a-f0-9]{64})  (.+)$') { throw 'Invalid checksum entry' }
        $expected = $Matches[1]
        $file = [IO.Path]::GetFullPath((Join-Path $releaseRoot $Matches[2]))
        if (!$file.StartsWith($releaseRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Unsafe release member' }
        [void]$expectedFiles.Add($file)
        if (!(Test-Path -LiteralPath $file -PathType Leaf) -or (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) { throw 'Release integrity check failed' }
    }
    foreach ($relative in @('backend/catalogx-server/build/install/catalogx-server', 'apps/web/dist', 'tools', 'deploy')) {
        foreach ($file in Get-ChildItem -LiteralPath (Join-Path $releaseRoot $relative) -File -Recurse) { if (!$expectedFiles.Contains($file.FullName)) { throw 'Unexpected executable release input' } }
    }
}
if ($Action -eq 'verify') { Verify-Release; Write-Output 'Release integrity verified'; exit 0 }
if ($Action -eq 'health') { $result = Invoke-RestMethod -Uri $HealthUrl -TimeoutSec 10; if ($result.status -ne 'UP') { throw 'Control plane is not ready' }; Write-Output 'Control plane is ready'; exit 0 }
Verify-Release
if (!$EnvironmentFile) { $EnvironmentFile = Join-Path $releaseRoot '.env' }
if (!(Test-Path -LiteralPath $EnvironmentFile)) { throw 'Provide a protected deployment environment file' }
$compose = @('--env-file', [IO.Path]::GetFullPath($EnvironmentFile), '-f', (Join-Path $releaseRoot 'deploy/compose/compose.yaml'), '-f', (Join-Path $releaseRoot 'deploy/compose/production.yaml'), '--profile', 'app')
if ($Action -eq 'stop') { & docker compose @compose stop }
elseif ($Action -eq 'upgrade') {
    if (!$BackupArchive -or $BackupSha256 -notmatch '^[a-fA-F0-9]{64}$') { throw 'Upgrade requires a backup archive and its separately saved SHA-256' }
    & $Python (Join-Path $releaseRoot 'tools/admin.py') verify ([IO.Path]::GetFullPath($BackupArchive)) --expected-sha256 $BackupSha256
    if ($LASTEXITCODE -ne 0) { throw 'Upgrade backup validation failed' }
    & docker compose @compose up -d --build --wait
}
else { & docker compose @compose up -d --build --wait }
if ($LASTEXITCODE -ne 0) { throw 'Deployment action did not complete; inspect local service diagnostics' }
