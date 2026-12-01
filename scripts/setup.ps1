$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$venv = Join-Path $root ".venv"
$py = Join-Path $venv "Scripts\python.exe"

if (-not (Test-Path -LiteralPath $venv)) {
    Write-Host "Creating venv with system Python..."
    & python -m venv $venv
    if ($LASTEXITCODE -ne 0) { throw 'Could not create the Python virtual environment.' }
}

Write-Host "Installing model-python requirements..."
& $py -m pip install -r (Join-Path $root "model-python\requirements.txt")
if ($LASTEXITCODE -ne 0) { throw 'Python dependency installation failed.' }

Write-Host "`nPython ready:"
& $py -c "import sys, fastapi, pandas, numpy; print(sys.version); print('fastapi', fastapi.__version__); print('demo mode: historical replay; training libraries not required')"
if ($LASTEXITCODE -ne 0) { throw 'Python dependency verification failed.' }

Write-Host "`nDone. Next:"
Write-Host "  1) scripts\start-model.ps1"
Write-Host "  2) scripts\start-backend.ps1"
Write-Host "  3) npm ci in frontend-web, then scripts\start-frontend.ps1 from the project root"
