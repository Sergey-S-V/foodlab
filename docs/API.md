# REST API и контракты

Base URL: Compose `http://localhost:8080`, kind `http://localhost:18080`. Все суммы — целые копейки, JSON UTF-8. UUID заказа не является средством авторизации: API локальный и открыт только локально.

| Method / path | Смысл |
|---|---|
| GET `/api/menu` | 6 блюд, Redis cache 10 минут |
| PUT `/api/cart/{session}` | items + address, Redis TTL 2 часа |
| GET `/api/cart/{session}` | копия корзины или пустая корзина |
| DELETE `/api/cart/{session}` | удалить корзину |
| POST `/api/orders/fake-checkout` | идемпотентная симуляция оплаты, 202 |
| GET `/api/orders/{uuid}` | CQRS snapshot заказа |
| GET `/api/orders` | последние 30 проекций |
| GET `/api/events` | последние 60 событий проекции |
| GET `/api/lab/stats` | агрегаты для панели |
| GET `/actuator/health` | состояние зависимостей |
| GET `/actuator/prometheus` | Spring/Micrometer metrics |
| POST `/load/start` | запуск k6, один тест одновременно |
| POST `/load/stop` | SIGINT текущему k6 |
| GET `/load/status` | конфигурация, status, серии и summary |
| GET `/load/stream` | SSE snapshot каждую секунду |
| GET `/load/report/{uuid}` | JSON отчёт завершённого теста |

Checkout body:

```json
{"items":[{"dishId":"pizza","quantity":1},{"dishId":"cake","quantity":2}],"address":"Пример улицы, 10"}
```

Header: `Idempotency-Key: demo-payment-123`. Допустимы 8–100 латинских букв/цифр/_/-. Items: 1–20 строк, quantity 1–20, адрес 1–300 символов. Невалидное тело/товар даёт 400, изменённое тело под использованным key — 409. Повтор успешного checkout возвращает тот же UUID и `replayed=true`.

GET snapshot включает `id,version,status,totalCents,items,address,traceId,at,courier`. `courier.simulated=true`; lat/lon условные, карта — SVG-схема. До первой Kafka проекции GET может кратковременно возвращать 404.

Load start:

```json
{"rate":1000,"duration":30,"vus":300,"scenario":"catalog"}
```

rate 1–3000, duration 5–300 секунд, max VU 10–1000. `catalog|mixed|checkout`. Пользователь не передаёт target URL, shell command или путь сценария. Runner всегда использует фиксированный `TARGET_URL=http://web` и встроенный test.js. Второй одновременный тест даёт 409. Итоговые `passed|failed|stopped` отличаются: ручная остановка не подтверждает SLO.

PowerShell пример:

```powershell
$body=@{items=@(@{dishId='pizza';quantity=1});address='Тестовый адрес'}|ConvertTo-Json -Depth 5
Invoke-RestMethod http://localhost:8080/api/orders/fake-checkout -Method Post -ContentType 'application/json; charset=utf-8' -Headers @{'Idempotency-Key'=[guid]::NewGuid().ToString()} -Body ([Text.Encoding]::UTF8.GetBytes($body))
```
