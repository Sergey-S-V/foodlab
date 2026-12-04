$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
# Локальный Kubernetes API в браузере. Процесс скрытый, bind только loopback.
$proxyReady=$false
try{Invoke-RestMethod http://localhost:8001/api/v1/namespaces/foodlab/pods -TimeoutSec 2|Out-Null;$proxyReady=$true}catch{}
if(-not $proxyReady){
 $proxyDirectory=Join-Path (Get-Location) '.tools'
 New-Item -ItemType Directory -Force $proxyDirectory|Out-Null
 $proxyProcess=Start-Process -FilePath (Get-Command kubectl).Source -ArgumentList @('--context','kind-foodlab','proxy','--port=8001','--address=127.0.0.1') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $proxyDirectory 'proxy.out.log') -RedirectStandardError (Join-Path $proxyDirectory 'proxy.err.log') -PassThru
 $proxyProcess.Id|Set-Content (Join-Path $proxyDirectory 'proxy.pid')
}
Write-Host 'Pods API: http://localhost:8001/api/v1/namespaces/foodlab/pods'
Write-Host 'To stop this proxy, use the PID recorded in .tools/proxy.pid.'
