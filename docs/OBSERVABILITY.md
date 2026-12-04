# Observability: что смотреть и зачем

## Метрики — ответ «сколько»

Откройте Grafana → FoodLab. Dashboard provisioned из Git, refresh 5 секунд. Первый минутный rate требует накопления нескольких samples.

```promql
# RPS всех HTTP API запросов
sum(rate(http_server_requests_seconds_count{uri=~"/api/.*"}[1m]))
# p95 по histogram buckets, значение в секундах
histogram_quantile(0.95, sum by(le)(rate(http_server_requests_seconds_bucket{uri=~"/api/.*"}[1m])))
# ошибки сервера (5xx), клиентские 4xx смотрите отдельно
sum(rate(http_server_requests_seconds_count{status=~"5.."}[1m]))
# очередь неопубликованных событий, отслеживайте её после остановки нагрузки
foodlab_outbox_pending
# нехватка DB connections
hikaricp_connections_pending
# память Java, не путать с памятью всего контейнера
sum by(application)(jvm_memory_used_bytes{area="heap"})
```

RabbitMQ встроенный exporter включён плагином. PostgreSQL/Redis exporters активны в `observe`. cAdvisor можно запустить `docker compose --profile observe up -d cadvisor`; его статистика в Docker Desktop/WSL иногда ограничена. `docker stats` остаётся прямой проверкой ресурсов.

В Kubernetes Prometheus получает адрес каждого pod через ServiceAccount и namespaced RBAC. Это позволяет наблюдать API replicas отдельно, а не случайный ответ одного балансируемого Service. История метрик Kubernetes monitoring в данном минимальном варианте ephemeral; добавление PVC — упражнение.

## Логи — ответ «что произошло»

В Compose Spring пишет JSON в общий volume `/logs`, каждый контейнер — отдельный файл. Logstash читает их и сохраняет index `foodlab-YYYY.MM.dd`. В Kibana создайте Data view `foodlab-*`, time field `@timestamp`, затем Discover. Примеры фильтров:

```text
service : "foodlab-worker"
message : "order=ВАШ-UUID"
traceId : "TRACE-ID-ИЗ-ИНТЕРФЕЙСА"
message : "originTraceId=TRACE-ID-ИЗ-ОПЛАТЫ"
level : "WARN" or level : "ERROR"
```

Текущий `traceId` — контекст конкретной операции, `originTraceId` внутри message — исходная оплата. Для сообщения scheduler без активного span текущий traceId может отсутствовать; исходный ID всё равно сохранён в заказе.

Если логов нет: `docker compose logs --tail=100 logstash`, проверьте Elasticsearch health и наличие файлов `docker compose exec worker sh -c 'ls /logs'`. File rotation ограничивает объём локальных логов. Старые индексы Elasticsearch нужно очищать или добавлять ILM самостоятельно.

## Трассы — ответ «где прошло время»

Micrometer Tracing + OpenTelemetry экспортирует OTLP HTTP в Tempo на 4318. В Grafana → Explore → Tempo вставьте traceId или используйте поиск по `service.name=foodlab-api`. По умолчанию sampling 10%; не каждый traceId из заказа будет записан. Для анализа одной операции установите `TRACE_SAMPLE=1` у приложений и пересоздайте их. Перед серьёзной нагрузкой верните 0.1. Для длительной нагрузки Tempo ограничен 1 ГБ с GOMEMLIMIT=768MiB и небольшими 20 МБ блоками: дефолтная буферизация иначе может перегружать локальный pod.

Spring HTTP, RabbitTemplate/listeners и KafkaTemplate имеют observation. Kafka projection использует batch listener: индивидуальные consumer traces зависят от поддержки batch instrumentation; для каждого заказа остаются originTraceId и история. SQL выполняется JdbcTemplate без отдельного JDBC instrumentation agent: DB spans автоматически не обещаются. Приборный набор показывает DB pool и длительность запроса целиком. Попробуйте добавить OTel Java agent, чтобы увидеть SQL spans.

При Outbox публикации после исходной HTTP-транзакции tracer context не восстанавливается автоматически. Связь по `originTraceId/orderId` доступна в событиях/логах. Продолжение исходного trace через сохранённый W3C traceparent в Outbox — продвинутое упражнение.

## Панель нагрузки

Вкладка «Лаборатория» получает **измеренные k6 points** через SSE. RPS и p95 на графиках относятся к завершённым запросам каждой секунды. Первый/последний bucket могут быть частичными. Итоговый p95/p99 считает сам k6 по всем samples; среднее секундных p95 этим значением не является.

Метрики бизнес-системы опрашиваются раз в 2 секунды: статусы, число проекций, pending Outbox и возраст самого старого заказа, ещё не имеющего первой проекции. Последняя величина не равна consumer lag Kafka и не измеряет запаздывание последующих обновлений уже существующей проекции. Kafka consumer lag смотрите в Kafka UI.
