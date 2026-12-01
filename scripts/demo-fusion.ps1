param([string]$BaseUrl='http://127.0.0.1:8080',[switch]$Historical)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$arguments=@((Join-Path $root 'scripts\demo_fusion.py'),'--base-url',$BaseUrl)
if ($Historical) { $arguments += '--historical' }
& (Join-Path $root '.venv\Scripts\python.exe') @arguments
if ($LASTEXITCODE -ne 0) { throw 'Fusion demo verification failed.' }
