$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dbDir = Join-Path $root "backend-java\data"

$conn = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($conn) {
    throw "Port 8080 is in use. Stop the backend before resetting the demo DB."
}

if (Test-Path -LiteralPath $dbDir) {
    Get-ChildItem -LiteralPath $dbDir -Filter "airtrace*.db*" | Remove-Item -Force
    Write-Host "Removed H2 demo DB under $dbDir"
} else {
    Write-Host "No H2 data directory; nothing to remove."
}

Write-Host "Next:"
Write-Host "  1) start backend"
Write-Host "  2) scripts\seed-demo.ps1"
