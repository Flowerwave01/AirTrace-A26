$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$py = Join-Path $root ".venv\Scripts\python.exe"
if (-not (Test-Path -LiteralPath $py)) {
    throw "venv not found. Run scripts\setup.ps1 first."
}
Set-Location -LiteralPath (Join-Path $root "model-python")
& $py -m uvicorn app:app --host 127.0.0.1 --port 8001
