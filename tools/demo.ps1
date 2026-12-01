param()
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $projectRoot
if (!(Test-Path -LiteralPath .env)) { throw 'Run tools/dev.ps1 start once to initialize .env.' }
$environmentLines = @(Get-Content -LiteralPath .env)
function Save-Setting([string]$Name, [string]$Value) {
    $script:environmentLines = @($script:environmentLines | Where-Object { !($_.StartsWith("$Name=")) }) + "$Name=$Value"
    [Environment]::SetEnvironmentVariable($Name,$Value,'Process')
}
foreach ($line in $environmentLines) { if ($line -match '^([A-Z][A-Z0-9_]*)=(.*)$') { [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process') } }
if (!$env:CATALOGX_DEMO_DATABASE_PASSWORD) { Save-Setting 'CATALOGX_DEMO_DATABASE_PASSWORD' ([Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))) }
Save-Setting 'CATALOGX_GRAVITINO_URL' 'http://127.0.0.1:8090'
Save-Setting 'CATALOGX_GRAVITINO_CONTAINER_URL' 'http://gravitino:8090'
Save-Setting 'CATALOGX_SWANLAKE_STATUS_URL' 'http://127.0.0.1:4215'
Save-Setting 'CATALOGX_SWANLAKE_STATUS_CONTAINER_URL' 'http://swanlake:4215'
Save-Setting 'CATALOGX_SWANLAKE_FLIGHT_URL' 'grpc://127.0.0.1:4214'
Save-Setting 'CATALOGX_SWANLAKE_FLIGHT_CONTAINER_URL' 'grpc://swanlake:4214'
$environmentLines | Set-Content -LiteralPath .env -Encoding utf8
docker compose --env-file .env -f deploy/compose/compose.yaml up -d --wait db
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL startup failed' }
function Sql([string]$Database, [string]$Statement) {
    $result = $Statement | docker exec -i catalogx-db-1 psql -qAt -v ON_ERROR_STOP=1 -U $env:CATALOGX_DATABASE_USERNAME -d $Database
    if ($LASTEXITCODE -ne 0) { throw 'Demo database initialization failed' }
    return ($result -join "`n")
}
if ((Sql 'postgres' "SELECT 1 FROM pg_roles WHERE rolname='catalogx_demo'") -ne '1') {
    $quotedPassword = $env:CATALOGX_DEMO_DATABASE_PASSWORD.Replace("'", "''")
    Sql 'postgres' "CREATE ROLE catalogx_demo LOGIN PASSWORD '$quotedPassword';" | Out-Null
}
if ((Sql 'postgres' "SELECT 1 FROM pg_database WHERE datname='catalogx_demo'") -ne '1') { Sql 'postgres' 'CREATE DATABASE catalogx_demo;' | Out-Null }
Sql 'catalogx_demo' @'
CREATE SCHEMA IF NOT EXISTS sales;
CREATE TABLE IF NOT EXISTS sales.orders (id BIGINT PRIMARY KEY, region VARCHAR(20) NOT NULL, amount NUMERIC(12,2) NOT NULL, order_date DATE NOT NULL);
INSERT INTO sales.orders SELECT n, (ARRAY['华东','华南','华北','西南'])[1+(n%4)], (10+(n%50000)/100.0)::NUMERIC(12,2), DATE '2026-01-01'+(n%300)::INTEGER FROM generate_series(1,100000) AS n WHERE NOT EXISTS (SELECT 1 FROM sales.orders);
GRANT CONNECT ON DATABASE catalogx_demo TO catalogx_demo;
GRANT USAGE ON SCHEMA sales TO catalogx_demo;
GRANT SELECT ON ALL TABLES IN SCHEMA sales TO catalogx_demo;
'@ | Out-Null
docker compose --env-file .env -f deploy/compose/upstreams.yaml up -d
if ($LASTEXITCODE -ne 0) { throw 'Upstream startup failed' }
$ready = $false
for ($attempt=0; $attempt -lt 90; $attempt++) {
    try { Invoke-RestMethod -Uri 'http://127.0.0.1:8090/api/version' -TimeoutSec 2 | Out-Null; $ready=$true; break } catch { Start-Sleep -Seconds 1 }
}
if (!$ready) { throw 'Gravitino is not ready; inspect the local service logs.' }
function Register([string]$Path, [object]$Body) {
    $response = Invoke-RestMethod -Uri "http://127.0.0.1:8090/api/$Path" -Method Post -ContentType 'application/json' -Headers @{Accept='application/vnd.gravitino.v1+json'} -Body ($Body | ConvertTo-Json -Depth 8) -SkipHttpErrorCheck -StatusCodeVariable status
    if ($status -notin @(200,201,409)) { throw "Gravitino initialization failed (HTTP $status)." }
}
Register 'metalakes' @{name='catalogx';comment='CatalogX local integration';properties=@{}}
Register 'metalakes/catalogx/catalogs' @{name='demo';type='RELATIONAL';provider='jdbc-postgresql';comment='Local read-only sample data';properties=@{'jdbc-url'='jdbc:postgresql://db:5432/catalogx_demo';'jdbc-database'='catalogx_demo';'jdbc-driver'='org.postgresql.Driver';'jdbc-user'='catalogx_demo';'jdbc-password'=$env:CATALOGX_DEMO_DATABASE_PASSWORD}}
Write-Output 'Real local services initialized. Gravitino: catalogx/demo/sales/orders; SwanLake: demo.sales.orders (100,000 synthetic rows).'
& "$PSScriptRoot/gradle.ps1" --no-daemon --console=plain :backend:catalogx-server:installDist
if ($LASTEXITCODE -ne 0) { throw 'Build failed before SQL readiness probe' }
$classpath = Join-Path $projectRoot 'backend/catalogx-server/build/install/catalogx-server/lib/*'
& java '--add-opens=java.base/java.nio=ALL-UNNAMED' -cp $classpath io.catalogx.plugins.swanlake.SwanLakeWarmup $env:CATALOGX_SWANLAKE_FLIGHT_URL
if ($LASTEXITCODE -ne 0) { throw 'SwanLake SQL readiness failed; inspect upstream service logs.' }
Write-Output 'Restart the CatalogX backend to load the new service configuration.'
