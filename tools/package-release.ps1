param(
    [string]$Version = '0.5.0-SNAPSHOT',
    [string]$OutputDirectory,
    [string]$Python = 'python',
    [switch]$SkipBuild
)
$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
if ($Version -notmatch '^\d+\.\d+\.\d+(?:-[A-Za-z0-9.-]+)?$') { throw 'Invalid release version' }
if (!$OutputDirectory) { $OutputDirectory = Join-Path $projectRoot 'out/releases' }
$outputRoot = [IO.Path]::GetFullPath($OutputDirectory)
$releaseName = "catalogx-$Version-$(Get-Date -AsUTC -Format 'yyyyMMddTHHmmssZ')"
$stage = [IO.Path]::GetFullPath((Join-Path $outputRoot $releaseName))
if (!$stage.StartsWith($outputRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Invalid release target' }
if (Test-Path -LiteralPath $stage) { throw 'Release directory already exists' }
if (!$SkipBuild) {
    & "$PSScriptRoot/gradle.ps1" --no-daemon check :backend:catalogx-server:installDist
    if ($LASTEXITCODE -ne 0) { throw 'Backend validation failed' }
    & npm --prefix (Join-Path $projectRoot 'apps/web') run lint
    if ($LASTEXITCODE -ne 0) { throw 'Frontend lint failed' }
    & npm --prefix (Join-Path $projectRoot 'apps/web') run test:unit
    if ($LASTEXITCODE -ne 0) { throw 'Frontend unit tests failed' }
    & npm --prefix (Join-Path $projectRoot 'apps/web') run test:ui
    if ($LASTEXITCODE -ne 0) { throw 'Frontend interaction tests failed' }
    & npm --prefix (Join-Path $projectRoot 'apps/web') run build
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed' }
}
$serverRelative = 'backend/catalogx-server/build/install/catalogx-server'
foreach ($required in @($serverRelative, 'apps/web/dist', 'backend/catalogx-server/build/reports/runtime-dependencies.txt')) {
    if (!(Test-Path -LiteralPath (Join-Path $projectRoot $required))) { throw "Missing release input: $required" }
}
New-Item -ItemType Directory -Path $stage -Force | Out-Null
foreach ($relative in @($serverRelative, 'apps/web/dist', 'deploy', 'docs', 'contracts/openapi')) {
    $source = Join-Path $projectRoot $relative
    $destination = Join-Path $stage $relative
    New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
    Copy-Item -LiteralPath $source -Destination $destination -Recurse
}
New-Item -ItemType Directory -Path (Join-Path $stage 'tools') -Force | Out-Null
foreach ($tool in @('admin.py', 'release.ps1', 'benchmark.py')) { Copy-Item -LiteralPath (Join-Path $PSScriptRoot $tool) -Destination (Join-Path $stage 'tools') }
foreach ($relative in @('README.md', 'CONTRIBUTING.md', '.env.example', '.dockerignore', 'THIRD_PARTY_NOTICES.md')) {
    Copy-Item -LiteralPath (Join-Path $projectRoot $relative) -Destination (Join-Path $stage $relative)
}
& $Python (Join-Path $projectRoot 'tools/license-report.py') --root $projectRoot --output (Join-Path $stage 'dependency-inventory.json')
if ($LASTEXITCODE -ne 0) { throw 'Dependency inventory generation failed' }
@{ version = $Version; builtAt = (Get-Date -AsUTC -Format o); deployment = 'single-control-plane'; source = 'local-working-tree'; validation = 'see docs/verification.md'; productLicense = 'undecided' } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $stage 'release.json') -Encoding utf8
$manifest = Get-ChildItem -LiteralPath $stage -File -Recurse | Sort-Object FullName | ForEach-Object {
    $relative = [IO.Path]::GetRelativePath($stage, $_.FullName).Replace('\', '/')
    if ($relative -match '(^|/)\.env($|\.)' -and $relative -ne '.env.example') { throw 'Release contains an environment file' }
    if ($relative -match '(^|/)(node_modules|local-data|__pycache__|test-results)(/|$)') { throw 'Release contains local artifacts' }
    "$((Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $relative"
}
$manifest | Set-Content -LiteralPath (Join-Path $stage 'SHA256SUMS') -Encoding utf8
$archive = Join-Path $outputRoot "$releaseName.zip"
if (Test-Path -LiteralPath $archive) { throw 'Release archive already exists' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::CreateFromDirectory($stage, $archive, [IO.Compression.CompressionLevel]::Optimal, $true)
@{ archive = $archive; sha256 = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant() } | ConvertTo-Json
