param(
    [string]$BaseUrl = "http://127.0.0.1:8080",
    [string]$Station = "A01",
    [ValidateSet('replay-exceedance','replay-normal','high','realtime')]
    [string]$Strategy = 'replay-exceedance'
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$py = Join-Path $root ".venv\Scripts\python.exe"
if (-not (Test-Path -LiteralPath $py)) {
    throw "venv not found. Run scripts\setup.ps1 first."
}
& $py (Join-Path $root "scripts\seed_demo.py") --base-url $BaseUrl --station $Station --strategy $Strategy
