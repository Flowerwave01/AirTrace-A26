$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'java-env.ps1')
Get-AirTraceJava | Out-Null
Set-Location -LiteralPath (Join-Path $root "backend-java")
& mvn spring-boot:run
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
