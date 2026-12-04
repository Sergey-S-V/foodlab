param([switch]$Observe,[switch]$SkipBuild)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
# Docker Desktop должен полностью завершить запуск, прежде чем kind создаст узел.
docker info --format '{{.ServerVersion}}' | Out-Null
if($LASTEXITCODE -ne 0){throw 'Docker is not ready. Wait for Docker Desktop to start, then run this script again.'}
$toolDir=Join-Path (Get-Location) '.tools'
New-Item -ItemType Directory -Force $toolDir|Out-Null
$kindExe=Join-Path $toolDir 'kind.exe'
if(-not (Test-Path $kindExe)){Invoke-WebRequest 'https://kind.sigs.k8s.io/dl/v0.30.0/kind-windows-amd64' -OutFile $kindExe}
$existingNodes=docker ps -a --format '{{.Names}}'
if($LASTEXITCODE -ne 0){throw 'Cannot list Docker containers. Check Docker Desktop before creating a cluster.'}
if($existingNodes -notcontains 'foodlab-control-plane'){
 & $kindExe create cluster --name foodlab --image kindest/node:v1.34.0 --config k8s/kind.yml
 if($LASTEXITCODE -ne 0){throw 'kind create failed. If docker logs reported No such container, restart Docker Desktop, wait until docker info succeeds, and retry. See docs/TROUBLESHOOTING.md.'}
}
if(-not $SkipBuild){docker compose build api1 web loadlab;if($LASTEXITCODE -ne 0){throw 'Build failed'}}
& $kindExe load docker-image foodlab/backend:local foodlab/web:local foodlab/loadlab:local --name foodlab
if($LASTEXITCODE -ne 0){throw 'kind image load failed'}
kubectl --context kind-foodlab apply -f k8s/core.yml
if($LASTEXITCODE -ne 0){throw 'Kubernetes apply failed'}
kubectl --context kind-foodlab -n foodlab create configmap app-env --from-env-file=k8s/app.env --dry-run=client -o yaml | kubectl --context kind-foodlab apply -f -
if($LASTEXITCODE -ne 0){throw 'Runtime ConfigMap failed'}
# Любая проверка использует явный context: чужой кластер не затрагивается.
foreach($dependency in @('postgres','redis','rabbitmq','zookeeper','kafka')){
 kubectl --context kind-foodlab -n foodlab rollout status "statefulset/$dependency" --timeout=420s
 if($LASTEXITCODE -ne 0){throw "Dependency not ready: $dependency"}
}
kubectl --context kind-foodlab -n foodlab wait --for=condition=complete job/kafka-init --timeout=420s
if($LASTEXITCODE -ne 0){throw 'Kafka topic initialization failed'}
kubectl --context kind-foodlab -n foodlab rollout status deployment/api --timeout=420s
if($LASTEXITCODE -ne 0){throw 'API rollout failed'}
if($Observe){& "$PSScriptRoot/k8s-observe.ps1"}
Write-Host 'Kubernetes ресторан: http://localhost:18080'
Write-Host 'RabbitMQ: http://localhost:15673 (foodlab / foodlab)'
Write-Host 'Для браузерного просмотра Pod API: kubectl --context kind-foodlab proxy --port=8001'
