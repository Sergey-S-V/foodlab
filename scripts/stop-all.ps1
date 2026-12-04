[CmdletBinding(SupportsShouldProcess=$true)]
param()
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
docker info --format '{{.ServerVersion}}' | Out-Null
if($LASTEXITCODE -ne 0){throw 'Start Docker Desktop first'}

# Только proxy нашего context; не завершаем другие процессы kubectl по старому PID.
$proxies=Get-CimInstance Win32_Process -Filter "Name='kubectl.exe'" | Where-Object {
 $_.CommandLine -match '--context\s+kind-foodlab\b' -and $_.CommandLine -match '\bproxy\b'
}
foreach($proxy in $proxies){
 if($PSCmdlet.ShouldProcess("FoodLab kubectl proxy PID $($proxy.ProcessId)",'Stop')){
  Stop-Process -Id $proxy.ProcessId -ErrorAction SilentlyContinue
 }
}
# stop сохраняет контейнеры, сети, volumes и связь Jenkins с сетью kind.
if($PSCmdlet.ShouldProcess('FoodLab Compose: application, monitoring, logs, CI','Stop')){
 docker compose --profile observe --profile logs --profile ci stop --timeout 60
 if($LASTEXITCODE -ne 0){throw 'Compose stop failed'}
}
$nodes=@(docker ps -a --filter 'label=io.x-k8s.kind.cluster=foodlab' --format '{{.Names}}')
if($LASTEXITCODE -ne 0){throw 'Cannot inspect FoodLab kind nodes'}
if($nodes.Count -gt 0 -and $PSCmdlet.ShouldProcess(($nodes -join ', '),'Stop Kubernetes node containers')){
 # Останавливаем Docker node, а не удаляем kind cluster: PVC остаются внутри node.
 docker stop --time 60 @nodes
 if($LASTEXITCODE -ne 0){throw 'Kubernetes node stop failed'}
}
Write-Host 'For resume: powershell -ExecutionPolicy Bypass -File scripts/resume-all.ps1'
