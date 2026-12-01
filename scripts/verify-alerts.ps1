param()
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'java-env.ps1')
$java=Get-AirTraceJava
$logs=Join-Path $root 'logs\verify-alerts'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
$jar=Join-Path $root 'backend-java\target\airtrace-backend-0.1.0-SNAPSHOT.jar'
if (-not(Test-Path -LiteralPath $jar)) { throw 'Run Maven package first.' }
if (Get-NetTCPConnection -LocalPort 18280 -State Listen -ErrorAction SilentlyContinue) { throw 'Test port 18280 is occupied.' }
$process=$null
try {
    $process=Start-Process -FilePath $java -ArgumentList @('-jar',('"'+$jar+'"'),'--server.port=18280','--spring.datasource.url=jdbc:h2:mem:alertverify','--app.alert.scan-enabled=true') -WorkingDirectory (Join-Path $root 'backend-java') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logs 'backend.out.log') -RedirectStandardError (Join-Path $logs 'backend.err.log')
    $ready=$false
    for ($i=0;$i -lt 40;$i++) {
        try { if ((Invoke-RestMethod 'http://127.0.0.1:18280/actuator/health' -TimeoutSec 1).status -eq 'UP') { $ready=$true;break } } catch { }
        Start-Sleep -Milliseconds 500
    }
    if (-not $ready) { throw 'Test backend did not become ready.' }
    & (Join-Path $root '.venv\Scripts\python.exe') (Join-Path $root 'scripts\verify_alerts.py') --base-url 'http://127.0.0.1:18280'
    if ($LASTEXITCODE -ne 0) { throw 'Automatic alerts/SSE HTTP verification failed.' }
} finally {
    if ($process) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
}
