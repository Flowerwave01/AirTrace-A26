param([switch]$FullDataset)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'java-env.ps1')
$java=Get-AirTraceJava
$logs=Join-Path $root 'logs\verify-fusion'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
$jar=Join-Path $root 'backend-java\target\airtrace-backend-0.1.0-SNAPSHOT.jar'
if (-not(Test-Path -LiteralPath $jar)) { throw 'Run Maven package first.' }
if (Get-NetTCPConnection -LocalPort 18180 -State Listen -ErrorAction SilentlyContinue) { throw 'Test port 18180 is occupied.' }
$process=$null
try {
    $process=Start-Process -FilePath $java -ArgumentList @('-Xmx2g','-jar',('"'+$jar+'"'),'--server.port=18180','--spring.datasource.url=jdbc:h2:mem:fusionverify') -WorkingDirectory (Join-Path $root 'backend-java') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logs 'backend.out.log') -RedirectStandardError (Join-Path $logs 'backend.err.log')
    $ready=$false
    for ($i=0;$i -lt 40;$i++) {
        try { if ((Invoke-RestMethod 'http://127.0.0.1:18180/actuator/health' -TimeoutSec 1).status -eq 'UP') { $ready=$true;break } } catch { }
        Start-Sleep -Milliseconds 500
    }
    if (-not $ready) { throw 'Test backend did not become ready.' }
    $arguments=@((Join-Path $root 'scripts\demo_fusion.py'),'--base-url','http://127.0.0.1:18180','--historical')
    if ($FullDataset) { $arguments += '--upload-full' }
    & (Join-Path $root '.venv\Scripts\python.exe') @arguments
    if ($LASTEXITCODE -ne 0) { throw 'Fusion HTTP verification failed.' }
    $contract=Invoke-RestMethod 'http://127.0.0.1:18180/v3/api-docs'
    foreach ($path in @('/api/v1/ingest/files','/api/v1/ingest/batches/{batchId}','/api/v1/stations/{stationId}/fusion')) {
        if (-not $contract.paths.$path) { throw "Missing OpenAPI path: $path" }
    }
} finally {
    if ($process) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
}
