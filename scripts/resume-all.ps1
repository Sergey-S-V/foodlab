[CmdletBinding(SupportsShouldProcess=$true)]
param()
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
docker info --format '{{.ServerVersion}}' | Out-Null
if($LASTEXITCODE -ne 0){throw 'Start Docker Desktop first'}
$nodes=@(docker ps -a --filter 'label=io.x-k8s.kind.cluster=foodlab' --format '{{.Names}}')
if($LASTEXITCODE -ne 0){throw 'Cannot inspect FoodLab kind nodes'}
if($nodes.Count -gt 0 -and $PSCmdlet.ShouldProcess(($nodes -join ', '),'Start existing Kubernetes node containers')){
 docker start @nodes
 if($LASTEXITCODE -ne 0){throw 'Kubernetes node start failed'}
}
# Compose start проверяет зависимости через inspect. После перезапуска Docker Desktop
# inspect иногда возвращает старое exited, хотя контейнер уже работает.
# Запускаем только контейнеры этого Compose-проекта напрямую; готовность проверяем ниже.
if($PSCmdlet.ShouldProcess('Existing FoodLab Compose containers','Start')){
 $containers=@(docker compose --profile observe --profile logs --profile ci ps -a --format '{{.Name}}')
 if($LASTEXITCODE -ne 0){throw 'Cannot list FoodLab containers'}
 if($containers.Count -eq 0){throw 'No FoodLab containers; run scripts/start.ps1 -Observe -Logs -CI first'}
 docker start @containers
 if($LASTEXITCODE -ne 0){throw 'Container start failed; check the Docker error above'}
}
function Wait-FoodLab($baseUrl){
 for($attempt=0;$attempt -lt 120;$attempt++){
  try{
   $health=Invoke-RestMethod "$baseUrl/actuator/health" -TimeoutSec 3
   if($health.status -eq 'UP'){Write-Host "Ready: $baseUrl";return}
  }catch{}
  Start-Sleep -Seconds 2
 }
 throw "API not ready: $baseUrl. Check docker compose logs or kubectl --context kind-foodlab -n foodlab get pods"
}
if(-not $WhatIfPreference){
 Wait-FoodLab 'http://localhost:8080'
 if($nodes.Count -gt 0){
  Wait-FoodLab 'http://localhost:18080'
  & "$PSScriptRoot/k8s-browser.ps1"
 }
 Write-Host 'Grafana: http://localhost:3000/d/foodlab/foodlab'
 Write-Host 'Jenkins: http://localhost:8082; SonarQube: http://localhost:9000'
 Write-Host 'CI and observability services may need additional startup time.'
}
