param([string]$BaseUrl='http://localhost:8080')
$ErrorActionPreference='Stop'
function Assert($condition,$message){if(-not $condition){throw $message}}
$menu=Invoke-RestMethod "$BaseUrl/api/menu";Assert ($menu.Count -eq 6) 'Menu must have 6 dishes'
$key=[guid]::NewGuid().ToString();$headers=@{'Idempotency-Key'=$key}
$body=@{items=@(@{dishId='pizza';quantity=1});address='Smoke-тест'}|ConvertTo-Json -Depth 5
$order=Invoke-RestMethod "$BaseUrl/api/orders/fake-checkout" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
$again=Invoke-RestMethod "$BaseUrl/api/orders/fake-checkout" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
Assert ($order.id -eq $again.id) 'Idempotency failed'
$seen=@{};$delivered=$false
for($i=0;$i -lt 90;$i++){
 try { $view=Invoke-RestMethod "$BaseUrl/api/orders/$($order.id)";if(-not $seen.ContainsKey($view.status)){Write-Host "$($view.status) version=$($view.version) progress=$($view.courier.progress)%";$seen[$view.status]=$true};if($view.status -eq 'DELIVERED'){$delivered=$true;break} } catch {}
 Start-Sleep -Seconds 1
}
Assert $delivered 'Order did not reach DELIVERED in 90 seconds'
Assert ($view.courier.progress -eq 100) 'Courier did not arrive'
Write-Host "PASS: menu, checkout, idempotency, CQRS, kitchen, courier. Order: $($order.id)"
