$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'java-env.ps1')
$venvPython = Join-Path $root ".venv\Scripts\python.exe"

Write-Host "=== AirTrace environment ==="
Write-Host "Project : $root"
try {
    $java = Get-AirTraceJava
    & $java -version
} catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
}

Write-Host "`n=== Maven ==="
& mvn -v

Write-Host "`n=== Python venv ==="
if (Test-Path -LiteralPath $venvPython) {
    & $venvPython --version
    & $venvPython -c "import fastapi, pandas, numpy; print('fastapi', fastapi.__version__); print('pandas', pandas.__version__); print('numpy', numpy.__version__); print('mode: historical replay, no trained model required')"
} else {
    Write-Host "venv NOT FOUND: run scripts\setup.ps1" -ForegroundColor Yellow
}

Write-Host "`n=== Ports ==="
foreach ($port in @(8080, 8001, 5173)) {
    $conn = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    if ($conn) {
        Write-Host "port $port BUSY pid=$($conn.OwningProcess -join ',')" -ForegroundColor Yellow
    } else {
        Write-Host "port $port free"
    }
}

Write-Host "`n=== Data ==="
$data = $env:AIRTRACE_REPLAY_CSV
if (-not $data) {
    $data = Join-Path $root 'data\raw\vocs_dataset.csv'
    if (-not (Test-Path -LiteralPath $data -PathType Leaf)) {
        $data = Join-Path $root 'data\fixtures\vocs_demo_synthetic.csv'
    }
}
if (Test-Path -LiteralPath $data) {
    $size = (Get-Item -LiteralPath $data).Length
    Write-Host "$data ($size bytes)"
} else {
    Write-Host "data missing" -ForegroundColor Red
}
