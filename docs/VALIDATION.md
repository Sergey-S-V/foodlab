# Результаты проверки

Проверено 8 октября 2026 года на этой машине. Docker Desktop 28.0.4, Linux containers/WSL2, 4 CPU, около 16 ГБ Docker memory. Backend target/runtime Java 21, проверка Maven на хосте JDK 25.0.2. Все сервисы, Git, CI и Kubernetes локальны.

## Тесты и функциональность

- **27 тестов** проходят: 8 Domain, 9 REST/cache/TTL, 5 Outbox/ack/failure, 5 PostgreSQL Testcontainers.
- Сквозной заказ в Compose и kind доходит до DELIVERED, progress=100. Повтор оплаты возвращает тот же UUID.
- В браузере проверены меню, корзина, фейковая оплата, маршрут, CQRS события и SSE-графики.
- SonarQube main: Quality Gate **PASSED**, покрытие нового кода **86,0%**, новых замечаний **0**.
- Локальный [PR №1](http://localhost:3001/student/foodlab/pulls/1) прошёл [Jenkins PR build №6](http://localhost:8082/job/foodlab/job/PR-1/6/). PR проверяет merge candidate с main; CD ограничен main.

## Измеренная нагрузка

Профиль mixed: 80% GET меню, 10% POST фейковой оплаты, 10% GET последних заказов. Все VU создаются до измерения. Результаты относятся к прогретым JVM; отдельные остановленные/неуспешные эксперименты не считаются подтверждением SLO.

| Профиль | Длительность | Запросов | Фактические RPS | p95 / p99, мс | Ошибки / dropped |
|---|---:|---:|---:|---:|---:|
| catalog | 30 с | 30 001 | 1000,06 | 2,50 / 6,91 | 0 / 0 |
| mixed | 30 с | 30 001 | 999,37 | 61,83 / 141,16 | 0 / 0 |
| mixed | 120 с | 120 000 | 1000,01 | 14,58 / 46,68 | 0 / 0 |
| mixed, финальная batch-публикация | 60 с | 60 000 | 999,95 | 43,24 / 103,97 | 0 / 0 |
| mixed, Kubernetes web-runner | 30 с | 30 002 | 999,73 | 41,12 / 98,75 | 0 / 0 |
| mixed, Kubernetes Jenkins main №10 | 30 с | 30 001 | 999,14 | 60,15 / 200,95 | 0 / 0 |

JSON доказательства: [30 с](results/mixed-1000-30s.json), [120 с](results/mixed-1000-120s.json), [финальные 60 с](results/mixed-1000-60s.json), [каталог](results/catalog-1000-30s.json). Во время проверок инструменты Compose и локальный kind оставались запущены; финальные 60 секунд также пересекались с CI rollout. Профиль, конфигурация и время сохранены в JSON.

После финального теста **26 926 заказов доставлены**, pending Outbox=0, очередь первых проекций пуста, Rabbit ready/unacked=0: [снимок дренирования](results/workflow-drained.json). HTTP 202 и дренирование фоновой работы проверены отдельно.

Отдельный Kubernetes web-runner: [отчёт](results/kubernetes-mixed-1000.json). После Jenkins main №10 в Kubernetes **44 724 заказа доставлены**, pending Outbox=0, projection lag=0: [снимок](results/kubernetes-workflow-drained.json).

## Инфраструктура и наблюдаемость

- Prometheus: все 9 Compose scrape targets UP, включая Java roles, Redis/PostgreSQL exporters, RabbitMQ, k6 runner и cAdvisor.
- Grafana FoodLab dashboard provisioned; Tempo search реально возвращает трассы foodlab-worker/API через datasource proxy.
- Elasticsearch получил JSON-логи приложения; Kibana доступна. Kafka UI показывает orders.events; Rabbit Management — kitchen/courier/DLQ.
- Kubernetes: инфраструктура StatefulSet/PVC, три Java роли, web/runner, Prometheus/Grafana/Tempo; Kafka init Job завершён. [Pods API](http://localhost:8001/api/v1/namespaces/foodlab/pods) доступен через скрытый локальный proxy.
- Обнаруженный OOM Tempo устранён увеличением pod limit до 1 ГБ, Go memory budget и малыми блоками. Новый pod READY, Compose /ready отвечает ready.

## CI/CD

Полный [Jenkins main build №10](http://localhost:8082/job/foodlab/job/main/10/) завершился **SUCCESS**: checkout → 27 тестов → JaCoCo → Sonar gate → Docker images → kind image load → Kubernetes rollout → HTTP readiness → заказ до DELIVERED → прогрев → k6 mixed 1000 RPS. [Измеряемая фаза](results/jenkins-main-10-performance.json): 30 001 запрос, p95=60,15 мс, p99=200,95 мс, ошибки=0, dropped=0; все thresholds выполнены.

Двухминутная [холодная фаза](results/jenkins-main-10-warmup.json) дала 943,75 RPS, p95=450,69 мс, dropped=6750 и **не прошла** thresholds. Она сохраняется отдельно и не входит в итоговый gate, который проверяет прогретый сервис. Поэтому результат не подтверждает 1000 RPS сразу после запуска. Ранее провал измеряемого gate вызвал настоящий rollback пяти deployments; пороги измеряемой фазы не ослаблялись.

## Границы результата

1000 mixed HTTP RPS означает около **100 новых оплаченных заказов/с**, а не 1000 новых заказов/с. При росте CPU конкуренции и на холодных JVM короткие тесты показывали провал latency/dropped thresholds; CI не скрывает это и не ослабляет пороги. 120 секунд подтверждают измеренное окно, а не многосуточный soak. Для другого оборудования, длительности и профиля необходим новый тест.
