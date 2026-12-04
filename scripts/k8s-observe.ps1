$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
kubectl --context kind-foodlab -n foodlab create configmap monitoring-config --from-file=prometheus.yml=infra/prometheus/kubernetes.yml --from-file=tempo.yml=infra/tempo.yml --from-file=sources.yml=infra/grafana/provisioning/datasources/sources.yml --from-file=default.yml=infra/grafana/provisioning/dashboards/default.yml --from-file=foodlab.json=infra/grafana/dashboards/foodlab.json --dry-run=client -o yaml | kubectl --context kind-foodlab apply -f -
if($LASTEXITCODE -ne 0){throw 'ConfigMap failed'}
kubectl --context kind-foodlab apply -f k8s/observe.yml
if($LASTEXITCODE -ne 0){throw 'Monitoring apply failed'}
Write-Host 'Kubernetes Grafana: http://localhost:13000/d/foodlab/foodlab'
Write-Host 'Kubernetes Prometheus: http://localhost:18090/targets'
