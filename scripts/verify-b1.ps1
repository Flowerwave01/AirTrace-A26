$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$scratch = Join-Path $root 'logs\verify-b1'
New-Item -ItemType Directory -Path $scratch -Force | Out-Null
. (Join-Path $PSScriptRoot 'java-env.ps1')
$java = Get-AirTraceJava
$python = Join-Path $root '.venv\Scripts\python.exe'
$jar = Join-Path $root 'backend-java\target\airtrace-backend-0.1.0-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Run Maven package before this verification.' }
$model = $null
$backend = $null

function Stop-OwnedTree([int]$ProcessId) {
    $children = @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$ProcessId" -ErrorAction SilentlyContinue)
    foreach ($child in $children) { Stop-OwnedTree -ProcessId $child.ProcessId }
    Stop-Process -Id $ProcessId -Force -ErrorAction SilentlyContinue
}

try {
    foreach ($port in @(18001, 18080)) {
        if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
            throw "Test port already occupied: $port"
        }
    }
    $model = Start-Process -FilePath $python -ArgumentList @('-m','uvicorn','app:app','--host','127.0.0.1','--port','18001') -WorkingDirectory (Join-Path $root 'model-python') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $scratch 'model-smoke.out.log') -RedirectStandardError (Join-Path $scratch 'model-smoke.err.log')
    $backend = Start-Process -FilePath $java -ArgumentList @('-jar', ('"' + $jar + '"'), '--server.port=18080', '--spring.datasource.url=jdbc:h2:mem:b1smoke', '--app.python.base-url=http://127.0.0.1:18001') -WorkingDirectory (Join-Path $root 'backend-java') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $scratch 'backend-smoke.out.log') -RedirectStandardError (Join-Path $scratch 'backend-smoke.err.log')
    $ready = $false
    for ($attempt=0; $attempt -lt 30; $attempt++) {
        try {
            $health = Invoke-RestMethod 'http://127.0.0.1:18080/actuator/health' -TimeoutSec 1
            $modelHealth = Invoke-RestMethod 'http://127.0.0.1:18001/health' -TimeoutSec 1
            if ($health.status -eq 'UP' -and $modelHealth.status -eq 'UP') { $ready=$true; break }
        } catch { }
        Start-Sleep -Milliseconds 500
    }
    if (-not $ready) { throw 'Test services did not become ready' }
    $normal = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/stations/A01/demo/history-replay?scenario=normal').data
    if ($normal.semantics.mode -ne 'HISTORY_REPLAY' -or $normal.summary.peakP50 -ge 70) { throw 'normal replay failed' }
    & $python (Join-Path $root 'scripts\seed_demo.py') --base-url 'http://127.0.0.1:18080'
    if ($LASTEXITCODE -ne 0) { throw 'seed failed' }
    $forecast = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/stations/A01/forecast').data
    if ($forecast.degraded -or $forecast.points.Count -ne 24 -or $forecast.modelVersion -ne 'history-replay-v1') { throw 'historical replay did not pass' }
    $issued = [DateTimeOffset]::Parse($forecast.issuedAt)
    if (([DateTimeOffset]::Parse($forecast.points[0].ts)-$issued).TotalMinutes -ne 15) { throw 'first step wrong' }
    if (([DateTimeOffset]::Parse($forecast.points[23].ts)-$issued).TotalMinutes -ne 360) { throw 'last step wrong' }
    if ($forecast.semantics.trained -or $forecast.drivers.Count -ne 0) { throw 'semantics wrong' }
    if (-not $forecast.semantics.isDemo -or $forecast.semantics.mode -ne 'HISTORY_REPLAY') { throw 'demo marker missing' }
    if ($null -ne $forecast.summary.exceedanceProbability) { throw 'probability must remain empty' }
    foreach ($point in $forecast.points) {
        if ($point.p10 -ne $point.p50 -or $point.p50 -ne $point.p90) { throw 'replay cannot invent quantiles' }
    }
    Push-Location -LiteralPath (Join-Path $root 'model-python')
    try {
        $expectedHash = & $python -c 'import hashlib; from replay_selection import replay_csv_path; print(hashlib.sha256(replay_csv_path().read_bytes()).hexdigest())'
        if ($LASTEXITCODE -ne 0) { throw 'Could not hash the replay CSV.' }
    } finally { Pop-Location }
    if ($forecast.semantics.replaySource.datasetSha256 -ne $expectedHash) { throw 'source checksum mismatch' }
    $overview = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/park/overview').data
    if ($overview.kpi.stationsOnline -ne 1 -or $overview.quality.validCount -ne 96) { throw 'overview quality wrong' }
    if ($overview.forecastSemantics.mode -ne 'HISTORY_REPLAY') { throw 'overview lost replay label' }
    $event = @($overview.alerts | Where-Object ruleCode -eq 'R2_FORECAST')[0]
    if (-not $event) { throw 'forecast alert missing' }
    $ack = (Invoke-RestMethod ("http://127.0.0.1:18080/api/v1/alerts/"+$event.alertId+'/ack') -Method Post -ContentType 'application/json' -Body '{"operator":"smoke-test","note":"verified"}').data
    $closed = (Invoke-RestMethod ("http://127.0.0.1:18080/api/v1/alerts/"+$event.alertId+'/close') -Method Post -ContentType 'application/json' -Body '{"operator":"smoke-test","reason":"demo verification complete"}').data
    if ($ack.status -ne 'ACK' -or $closed.status -ne 'CLOSED' -or $closed.timeline.Count -ne 3) { throw 'lifecycle failed' }
    if ($closed.message -notmatch '历史回放') { throw 'alert lost demo label' }
    $backtest = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/system/backtest').data
    if ($backtest.status -ne 'NOT_RUN' -or $null -ne $backtest.smape6h -or $null -ne $backtest.eventF1) { throw 'backtest placeholder wrong' }
    # Exercise R1 separately; this is an explicit injected demo value, not an inferred event.
    $injection = @{ stationId='A01'; source='MANUAL'; sourceId='gas-injection'; sourceGroup='GAS'; readings=@(@{timestamp=$forecast.issuedAt; rto_out_conc=103.52}) } | ConvertTo-Json -Depth 5
    Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/ingest/readings' -Method Post -ContentType 'application/json' -Body $injection | Out-Null
    $r1 = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/alerts?status=OPEN').data | Where-Object ruleCode -eq 'R1_CURRENT'
    if (-not $r1) { throw 'current measurement rule missing' }
    $contract = Invoke-RestMethod 'http://127.0.0.1:18080/v3/api-docs'
    if (-not $contract.paths.'/api/v1/alerts/{alertId}/close') { throw 'OpenAPI close missing' }
    if (-not $contract.paths.'/api/v1/stations/{stationId}/demo/history-replay') { throw 'OpenAPI history replay missing' }
    if (-not $contract.paths.'/api/v1/system/backtest') { throw 'OpenAPI backtest placeholder missing' }
    Stop-OwnedTree -ProcessId $model.Id
    $model = $null
    $fallback = (Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/stations/A01/forecast').data
    if (-not $fallback.degraded -or $fallback.modelVersion -ne 'fallback-last-value-demo') { throw 'fallback failed' }
    if ($fallback.semantics.mode -ne 'LAST_VALUE_DEMO' -or $null -ne $fallback.summary.exceedanceProbability) { throw 'fallback label wrong' }
    try {
        Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/stations/A01/demo/history-replay' | Out-Null
        throw 'explicit replay must fail without the data service'
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -ne 503) { throw }
    }
    $result = [ordered]@{
        database='isolated in-memory H2; original file untouched'
        inputRows=96; forecastPoints=$forecast.points.Count
        current=$overview.kpi.currentVocs; forecastPeak=$forecast.summary.peakP50
        firstOffsetMinutes=15; lastOffsetMinutes=360
        stationsOnline=$overview.kpi.stationsOnline; completeness=$overview.quality.completeness
        modelVersion=$forecast.modelVersion; trained=$forecast.semantics.trained
        mode=$forecast.semantics.mode; isDemo=$forecast.semantics.isDemo
        replaySource=$forecast.semantics.replaySource
        normalPeak=$normal.summary.peakP50
        backtestStatus=$backtest.status; smape6h=$backtest.smape6h; eventF1=$backtest.eventF1
        initialRules=@($overview.alerts.ruleCode); ack=$ack.status; close=$closed.status
        timelineActions=@($closed.timeline.action)
        fallbackVersion=$fallback.modelVersion; fallbackDegraded=$fallback.degraded
        openApiClose=$true
    }
    $result | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $scratch 'b1-smoke-result.json') -Encoding UTF8
    $result | ConvertTo-Json -Depth 8
} finally {
    if ($model) { Stop-OwnedTree -ProcessId $model.Id }
    if ($backend) { Stop-OwnedTree -ProcessId $backend.Id }
}
