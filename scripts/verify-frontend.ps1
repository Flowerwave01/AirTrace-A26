$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath (Join-Path $projectRoot 'frontend-web')
try {
    & npm run typecheck
    if ($LASTEXITCODE -ne 0) { throw 'TypeScript check failed.' }
    & npm run build
    if ($LASTEXITCODE -ne 0) { throw 'Production build failed.' }
} finally { Pop-Location }
