param([ValidateSet('start', 'stop', 'status')][string]$Action = 'start')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$localDirectory = Join-Path $projectRoot 'local-data'
$pidFile = Join-Path $localDirectory 'runtime.json'
New-Item -ItemType Directory -Path $localDirectory -Force | Out-Null
Set-Location -LiteralPath $projectRoot

function Stop-OwnedProcess([int]$ProcessNumber, [string]$ExpectedMarker) {
    if ($ProcessNumber -le 0) { return }
    $processInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$ProcessNumber" -ErrorAction SilentlyContinue
    if ($processInfo -and $processInfo.CommandLine -and $processInfo.CommandLine.Contains($projectRoot) -and $processInfo.CommandLine.Contains($ExpectedMarker)) {
        Stop-Process -Id $ProcessNumber -ErrorAction SilentlyContinue
    }
}
if ($Action -eq 'stop') {
    if (Test-Path -LiteralPath $pidFile) {
        $runtimeInfo = Get-Content -LiteralPath $pidFile -Raw | ConvertFrom-Json
        Stop-OwnedProcess $runtimeInfo.backend 'io.catalogx.server.CatalogxApplication'
        Stop-OwnedProcess $runtimeInfo.web 'vite'
        Set-Content -LiteralPath $pidFile -Value '{}' -Encoding utf8
    }
    Write-Output 'CatalogX application processes stopped. PostgreSQL data/container retained.'
    exit 0
}
if ($Action -eq 'status') {
    if (Test-Path -LiteralPath $pidFile) { Get-Content -LiteralPath $pidFile }
    docker compose --env-file .env -f deploy/compose/compose.yaml ps
    exit $LASTEXITCODE
}
if (Test-Path -LiteralPath $pidFile) {
    $previousRuntime = Get-Content -LiteralPath $pidFile -Raw | ConvertFrom-Json
    if ($previousRuntime.backend -and (Get-Process -Id $previousRuntime.backend -ErrorAction SilentlyContinue)) {
        throw 'CatalogX is already running. Use tools/dev.ps1 stop before restarting.'
    }
}
$environmentFile = Join-Path $projectRoot '.env'
if (!(Test-Path -LiteralPath $environmentFile)) {
    $databasePassword = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $bootstrapPassword = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    @(
        'CATALOGX_POSTGRES_PORT=15432',
        'CATALOGX_DATABASE_URL=jdbc:postgresql://127.0.0.1:15432/catalogx',
        'CATALOGX_DATABASE_USERNAME=catalogx',
        "CATALOGX_DATABASE_PASSWORD=$databasePassword",
        'CATALOGX_BOOTSTRAP_USERNAME=admin',
        "CATALOGX_BOOTSTRAP_PASSWORD=$bootstrapPassword",
        'CATALOGX_GRAVITINO_URL=',
        'CATALOGX_GRAVITINO_AUTHORIZATION=',
        'CATALOGX_SWANLAKE_STATUS_URL='
    ) | Set-Content -LiteralPath $environmentFile -Encoding utf8
    Write-Output 'Created .env with unique local credentials. Keep this file private.'
}
foreach ($line in Get-Content -LiteralPath $environmentFile) {
    if ($line -match '^([A-Z][A-Z0-9_]*)=(.*)$') { [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process') }
}
docker compose --env-file .env -f deploy/compose/compose.yaml up -d --wait db
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL startup failed' }
$gradleExecutable = Join-Path $projectRoot 'gradlew.bat'
if (Get-Command gradle -ErrorAction SilentlyContinue) {
    $installedGradleVersion = (& gradle --version) -join "`n"
    if ($installedGradleVersion -match '(?m)^Gradle 8\.10\.2\r?$') { $gradleExecutable = (Get-Command gradle).Source }
}
& $gradleExecutable --no-daemon --console=plain :backend:catalogx-server:installDist
if ($LASTEXITCODE -ne 0) { throw 'Backend build failed' }
npm --prefix apps/web ci --no-fund --no-audit
if ($LASTEXITCODE -ne 0) { throw 'Frontend install failed' }
$javaExecutable = (Get-Command java).Source
$classpath = Join-Path $projectRoot 'backend/catalogx-server/build/install/catalogx-server/lib/*'
$backendProcess = Start-Process -FilePath $javaExecutable -ArgumentList @('--add-opens=java.base/java.nio=ALL-UNNAMED', '-cp', $classpath, 'io.catalogx.server.CatalogxApplication') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $localDirectory 'backend.log') -RedirectStandardError (Join-Path $localDirectory 'backend-error.log')
$nodeExecutable = (Get-Command node).Source
$viteExecutable = Join-Path $projectRoot 'apps/web/node_modules/vite/bin/vite.js'
$webProcess = Start-Process -FilePath $nodeExecutable -ArgumentList @($viteExecutable, '--host', '127.0.0.1', '--port', '5173') -WorkingDirectory (Join-Path $projectRoot 'apps/web') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $localDirectory 'web.log') -RedirectStandardError (Join-Path $localDirectory 'web-error.log')
@{ backend = $backendProcess.Id; web = $webProcess.Id } | ConvertTo-Json | Set-Content -LiteralPath $pidFile -Encoding utf8
$ready = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    if ($backendProcess.HasExited -or $webProcess.HasExited) { break }
    try {
        $health = Invoke-RestMethod -Uri 'http://127.0.0.1:5188/health/ready' -TimeoutSec 2
        $webResponse = Invoke-WebRequest -Uri 'http://127.0.0.1:5173' -TimeoutSec 2
        if ($health.status -eq 'UP' -and $webResponse.StatusCode -eq 200) {
            $ready = $true
            break
        }
    } catch { }
    Start-Sleep -Seconds 1
}
if (!$ready) {
    Stop-OwnedProcess $backendProcess.Id 'io.catalogx.server.CatalogxApplication'
    Stop-OwnedProcess $webProcess.Id 'vite'
    Set-Content -LiteralPath $pidFile -Value '{}' -Encoding utf8
    throw 'CatalogX did not become ready. See local-data/backend*.log and web*.log.'
}
Write-Output 'CatalogX is ready at http://127.0.0.1:5173. Initial administrator credentials are in .env.'
