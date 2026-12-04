param([string]$Password='foodlab-admin-2026')
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
# Сначала создайте kind: Jenkins берёт kubeconfig через kind и работает внутри сети kind.
if(-not (Test-Path '.tools/kind.exe')){throw 'Run scripts/k8s-up.ps1 first'}
docker compose --profile ci up -d gitea sonarqube
if($LASTEXITCODE -ne 0){throw 'CI services failed'}
function Wait-Http($url){for($i=0;$i -lt 150;$i++){try{Invoke-RestMethod $url -TimeoutSec 4|Out-Null;return}catch{Start-Sleep -Seconds 2}};throw "Not ready: $url"}
Wait-Http 'http://localhost:3001/api/v1/version'
# Gitea user creation — повторный запуск оставляет уже существующего пользователя.
$users=docker compose exec -T --user git gitea gitea admin user list --config /data/gitea/conf/app.ini
if(-not ($users -match '\bstudent\b')){docker compose exec -T --user git gitea gitea admin user create --username student --password $Password --email student@foodlab.local --admin --must-change-password=false --config /data/gitea/conf/app.ini;if($LASTEXITCODE -ne 0){throw 'Gitea user creation failed'}}
$basic=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("student:$Password"));$headers=@{Authorization="Basic $basic"}
try{Invoke-RestMethod 'http://localhost:3001/api/v1/repos/student/foodlab' -Headers $headers|Out-Null}catch{Invoke-RestMethod 'http://localhost:3001/api/v1/user/repos' -Method Post -Headers $headers -ContentType application/json -Body '{"name":"foodlab","private":false,"default_branch":"main"}'|Out-Null}
Wait-Http 'http://localhost:9000/api/system/status'
$sonarAuth=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin'))
$sonarHeaders=@{Authorization="Basic $sonarAuth"}
# Не выводим токен в терминал; сохраняем в игнорируемый .env. При повторе используем сохранённый.
$envPath=Join-Path (Get-Location) '.env'
$existing=if(Test-Path $envPath){Get-Content $envPath -Raw}else{''}
if($existing -notmatch '(?m)^SONAR_TOKEN=.+$'){
 $sonarReady=$false
 for($i=0;$i -lt 150;$i++){try{$status=Invoke-RestMethod http://localhost:9000/api/system/status;if($status.status -eq 'UP'){$sonarReady=$true;break}}catch{};Start-Sleep 2}
 if(-not $sonarReady){throw 'SonarQube is not UP'}
 $token=Invoke-RestMethod 'http://localhost:9000/api/user_tokens/generate' -Method Post -Headers $sonarHeaders -Body @{name="foodlab-jenkins-$([guid]::NewGuid().ToString('N'))"}
 [IO.File]::WriteAllText($envPath,($existing+"`nSONAR_TOKEN=$($token.token)`nGITEA_PASSWORD=$Password`n"),[Text.UTF8Encoding]::new($false))
}
docker compose --profile ci up -d --build jenkins
if($LASTEXITCODE -ne 0){throw 'Jenkins start failed'}
$jenkinsId=docker compose ps -q jenkins
$networks=(docker inspect $jenkinsId|ConvertFrom-Json).NetworkSettings.Networks
if(-not $networks.kind){docker network connect kind $jenkinsId;if($LASTEXITCODE -ne 0){throw 'Cannot connect Jenkins to kind network'}}
Wait-Http 'http://localhost:8082/login'
Write-Host 'Jenkins: http://localhost:8082 (admin / same Password)'
Write-Host 'Gitea: http://localhost:3001/student/foodlab (student / same Password)'
Write-Host 'Commit the project and push to the local Gitea repository:'
Write-Host 'git init -b main'
Write-Host 'git add .'
Write-Host 'git commit -m "Create FoodLab project"'
Write-Host 'git remote add local http://localhost:3001/student/foodlab.git'
Write-Host 'git push -u local main'
Write-Host 'Jenkins scans branches/PR every minute. Open a local PR to see its test build.'
