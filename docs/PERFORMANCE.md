# Нагрузка, 1000 RPS и границы эксперимента

## Воспроизводимый тест

1. Запустите основной стенд. Дождитесь `/actuator/health` UP и прогрейте `/api/menu`.
2. Завершите тяжёлые фоновые сборки; зафиксируйте `docker info`, `docker stats`, активные профили и replicas.
3. Откройте Лабораторию → профиль 1000 RPS → 30 секунд. Затем повторите 120 секунд, чтобы исключить удачный краткий всплеск.
4. Скачайте JSON. Проверьте `achievedRps`, total requests, p95/p99, errorRate, checkFailures, droppedIterations и status.
5. После write-теста дождитесь дренирования Outbox/Rabbit/Kafka lag. Быстрый HTTP 202 ещё не доказывает завершённую доставку.

Три профиля делают разные эксперименты:

| Сценарий | HTTP запросы | Что нагружается |
|---|---|---|
| catalog | 100% GET `/api/menu` | Nginx, API, Redis, сериализация |
| mixed | 80% menu, 10% checkout, 10% recent orders | API + БД + брокеры + read-side |
| checkout | 100% POST fake-checkout | Транзакции, Outbox, кухня, курьер, проекции |

В каждом случае одна iteration = один HTTP запрос. Фоновые Kafka/Rabbit события в HTTP RPS не входят. «1000 RPS каталога» и «1000 новых заказов/с с непрерывной геолокацией» имеют различную стоимость. Отчёт обязательно должен называть сценарий.

## Почему constant-arrival-rate

Генератор задаёт скорость входящих запросов независимо от скорости ответов. При обычном цикле «отправил → подождал → отправил» медленный сервер уменьшает фактическую нагрузку, маскируя перегрузку. k6 увеличивает VU до заданного максимума. Когда свободных VU нет, считает dropped_iterations — не скрывает недостигнутый target.

VU — виртуальный пользователь, RPS — запросы/с. При 1000 RPS и 0.2 секунды ответа нужно около 200 одновременных VU. Все заданные VU создаются до начала измерения, чтобы их динамическая инициализация не искажала входную интенсивность. На слабой машине сам генератор может стать узким местом.

CI запускает отдельный 120-секундный прогрев при целевой интенсивности до измеряемых 30 секунд (`scripts/perf-cli.py --warmup`). Генератор — процесс k6 в Jenkins вне kind pod, сценарий тот же `loadlab/test.js`. Прогреваются JVM и полный поток фоновых бизнес-событий. Холодная фаза сохраняется в `warmup-summary.json`, но итоговый gate проверяет только измеряемую фазу: это проверка пропускной способности прогретого сервиса. В build main №10 холодная фаза не выполнила latency/dropped thresholds, а измеряемая фаза прошла; оба отчёта сохранены в [результатах](VALIDATION.md). Для ручного web-runner `scripts/perf.py --warmup` задаёт 30-секундный прогрев; перед измерением свежего развёртывания при необходимости повторите его. Каталог использует секундный L1 каждой replica поверх общего Redis L2: это компромисс небольшого окна устаревания ради производительности.

## Gate

Для любого профиля k6 требует:

- `http_req_failed < 1%`;
- `checks > 99%` — проверка бизнес-формы ответа, а не только отсутствия network error;
- p95 <250 мс и p99 <750 мс;
- dropped_iterations =0.

Exit code 0 означает выполненные thresholds. `achievedRps` включает окно итогового измерения k6, поэтому может немного отличаться от requestedRps даже при нулевых dropped. Сопоставляйте count и длительность, учитывайте gracefulStop. Остановленный вручную тест имеет status=stopped и не считается passed.

## Масштабирование

Compose запускает две API replicas за Nginx. Kubernetes:

```powershell
kubectl --context kind-foodlab -n foodlab scale deployment/api --replicas=3
kubectl --context kind-foodlab -n foodlab scale deployment/worker --replicas=2
kubectl --context kind-foodlab -n foodlab scale deployment/projector --replicas=2
```

Количество consumer threads projector =3 на pod, partitions=6. Больше 6 активных consumers в группе не увеличат параллелизм. Worker защищён SQL row locks; больше replicas не исправят насыщенный PostgreSQL диск. Redis cache общий, между API нет sticky sessions.

Основные параметры: DB_POOL=20 на процесс, число pod, Kafka partitions, Rabbit concurrency/prefetch, batch Outbox=200, cadence publisher=50мс, scheduler=1с и координаты раз в 5с. Общий pool всех процессов должен укладываться в PostgreSQL max_connections. Размер heap ограничивается контейнером. По умолчанию HTTP использует Tomcat pool до 200 обычных потоков: эксперимент с Java 21 virtual threads показал starvation в mixed-профиле с блокирующими synchronized/JDBC участками. `VIRTUAL_THREADS=true` оставлен для сравнения; в JDK 24+ monitor pinning изменён [JEP 491](https://openjdk.org/jeps/491).

Нет автоматической гарантии 1000 RPS на ноутбуке с одновременными Jenkins builds, Elasticsearch, Kafka, SonarQube и Kubernetes. На 4 CPU сравнивайте результаты с инструментами и без них; локальный kind делит CPU с генератором. Requests для API и runner повышены относительно фоновых pod, чтобы CFS не вытеснял генератор. Dashboard разбирает только нужные k6 metric points, а percentile завершённого bucket кешируется: observability самого генератора тоже имеет цену. Для проверки устойчивости пишите профиль теста и ресурсную конфигурацию рядом с результатом.

## Рост данных

Один заказ генерирует оплату, приготовление, готовность, отправление, обновления координат раз в 5 секунд и доставку. В полном checkout тесте 1000 RPS на 300 секунд создаёт до 300 тысяч заказов и миллионы событий. Начинайте с 10–100 RPS. Kafka retention задан 24 часа; PostgreSQL автоматически не очищается. Batch projection, индекс updated_at и короткий кеш публичной ленты уменьшают цену смешанного профиля. INFO логи координат отключены; события остаются видимыми в Kafka и CQRS.

Очистка завершённых Outbox после анализа:

```sql
DELETE FROM outbox WHERE kafka_sent AND rabbit_sent AND created_at < now()-interval '1 hour';
```

История событий и заказы остаются. Полный сброс (`docker compose down -v`) удаляет **все** volumes включая Grafana/CI/Gitea — выполняйте его только если намеренно хотите потерять данные стенда. Для обычной остановки достаточно `down` без `-v`.

Смысл долгого write soak-теста — проверить, что после нагрузки pending outbox/consumer lag не растут бесконечно и заказы достигают DELIVERED. HTTP thresholds сами по себе этот критерий не проверяют; используйте очередь и выборку заказов.
