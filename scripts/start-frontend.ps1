param([string]$BackendUrl='http://127.0.0.1:8080',[int]$Port=5173)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$env:API_PROXY_TARGET=$BackendUrl
Set-Location -LiteralPath (Join-Path $projectRoot 'frontend-web')
if (-not (Test-Path -LiteralPath 'node_modules')) { throw 'Run npm ci in frontend-web first.' }
& npm run dev -- --port $Port
