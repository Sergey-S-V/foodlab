param([int]$Rate=1000,[int]$Duration=30,[ValidateSet('catalog','mixed','checkout')][string]$Scenario='mixed',[string]$BaseUrl='http://localhost:8080')
$ErrorActionPreference='Stop'
$body=@{rate=$Rate;duration=$Duration;scenario=$Scenario;vus=300}|ConvertTo-Json
$run=Invoke-RestMethod "$BaseUrl/load/start" -Method Post -ContentType application/json -Body $body
Write-Host "Test $($run.id): $Scenario, target $Rate RPS. Open $BaseUrl → Лаборатория."
do {Start-Sleep -Seconds 2;$state=Invoke-RestMethod "$BaseUrl/load/status"} while($state.status -eq 'running')
$state.summary|Format-List
if($state.status -ne 'passed'){throw 'Performance thresholds failed; inspect reports and Grafana'}
