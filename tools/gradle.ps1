$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$gradleExecutable = $null
if (Get-Command gradle -ErrorAction SilentlyContinue) {
    $installedVersion = (& gradle --version) -join "`n"
    if ($installedVersion -match '(?m)^Gradle 8\.10\.2\r?$') { $gradleExecutable = (Get-Command gradle).Source }
}
if ($gradleExecutable) { & $gradleExecutable --project-dir $projectRoot @args }
elseif ($IsWindows) { & (Join-Path $projectRoot 'gradlew.bat') --project-dir $projectRoot @args }
else { & sh (Join-Path $projectRoot 'gradlew') --project-dir $projectRoot @args }
exit $LASTEXITCODE
