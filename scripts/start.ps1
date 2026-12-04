param([switch]$Observe,[switch]$Logs,[switch]$CI)
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
# Профили можно включать независимо. Основной сервис всегда стартует вместе с зависимостями.
$composeArgs=@('compose')
if($Observe){$composeArgs+=@('--profile','observe')}
if($Logs){$composeArgs+=@('--profile','logs')}
if($CI){$composeArgs+=@('--profile','ci')}
$composeArgs+=@('up','-d','--build')
& docker @composeArgs
if($LASTEXITCODE -ne 0){throw 'Docker Compose failed'}
$ready=$false
for($i=0;$i -lt 120;$i++){
 try { $health=Invoke-RestMethod http://localhost:8080/actuator/health; if($health.status -eq 'UP'){$ready=$true;break} } catch {}
 Start-Sleep -Seconds 2
}
if(-not $ready){throw 'API not ready. Run docker compose logs --tail=100 api1 worker projector'}
Write-Host 'Ресторан и нагрузочная лаборатория: http://localhost:8080'
Write-Host 'RabbitMQ: http://localhost:15672 (foodlab / foodlab)'
if($Observe){Write-Host 'Grafana: http://localhost:3000/d/foodlab/foodlab (admin / foodlab)'}
if($Logs){Write-Host 'Kibana: http://localhost:5601'}
if($CI){Write-Host 'Jenkins: http://localhost:8082; SonarQube: http://localhost:9000'}
