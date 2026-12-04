# FoodLab — сервис доставки еды

Локальный сервис доставки на **Java 21 и Spring Boot 3.5**. Пользователь выбирает блюда, оформляет заказ и оплачивает его в режиме симуляции. Заказ поступает на кухню, затем курьеру; интерфейс показывает статусы и движение курьера.

Реальные платёжные системы не подключены. Все компоненты разворачиваются локально в Docker Compose или Kubernetes (kind).

## Возможности

- Каталог, корзина с TTL, проверка цен на сервере и идемпотентное оформление заказа.
- Асинхронная кухня и доставка через RabbitMQ, повторы и очередь ошибок.
- Transactional Outbox, журнал событий Kafka и модель чтения CQRS.
- Метрики, трассировки и поиск по структурированным логам.
- Веб-панель нагрузки: сценарии, интенсивность, длительность и графики в реальном времени.
- Локальный CI/CD: Gitea, Jenkins, тесты, SonarQube, сборка образов и развёртывание в kind.

## Технологии

| Область | Компоненты |
|---|---|
| Backend | Java 21, Spring Boot, JDBC, Flyway |
| Данные | PostgreSQL, Redis, CQRS, Transactional Outbox |
| Сообщения | RabbitMQ, Kafka 3.9, ZooKeeper |
| Интерфейс и нагрузка | HTML/CSS/JavaScript, Nginx, Node.js, k6, SSE |
| Развёртывание | Docker Compose, Kubernetes, kind |
| Наблюдаемость | Prometheus, Grafana, OpenTelemetry, Tempo, Elasticsearch, Logstash, Kibana |
| CI/CD | Jenkins, SonarQube, JaCoCo, Gitea |
| Тестирование | JUnit, Mockito, Testcontainers, сквозные проверки |

## Запуск

Нужен Docker Desktop с Linux containers и работающий Docker Engine. Полный набор сервисов требует нескольких ГБ диска и значительного объёма памяти; профили мониторинга, логирования и CI можно включать отдельно. Для сборки Java вне Docker нужны JDK 21 и Maven 3.9+.

Откройте PowerShell в корне клонированного репозитория:

```powershell
# Приложение и мониторинг
powershell -ExecutionPolicy Bypass -File scripts/start.ps1 -Observe

# Полный стек, включая логи и CI
powershell -ExecutionPolicy Bypass -File scripts/start.ps1 -Observe -Logs -CI
```

После сообщения `Ready` или успешного завершения скрипта откройте [ресторан](http://localhost:8080/). Первое скачивание и запуск могут занять несколько минут.

Для Linux/macOS:

```sh
docker compose --profile observe up -d --build
# Все профили:
docker compose --profile observe --profile logs --profile ci up -d --build
```

## Остановка и повторный запуск

```powershell
# Сохранить контейнеры и данные
powershell -ExecutionPolicy Bypass -File scripts/stop-all.ps1
# Запустить существующий стек; Docker Desktop должен работать
powershell -ExecutionPolicy Bypass -File scripts/resume-all.ps1
```

После удаления контейнеров используйте `start.ps1`. Команда `docker compose down -v` удаляет данные Compose.

## Kubernetes

Установите `kubectl`. Скрипт загрузит kind в локальную папку `.tools` и создаст кластер `foodlab`:

```powershell
powershell -ExecutionPolicy Bypass -File scripts/k8s-up.ps1 -Observe
# Если образы приложения уже собраны:
powershell -ExecutionPolicy Bypass -File scripts/k8s-up.ps1 -Observe -SkipBuild
kubectl --context kind-foodlab get nodes
kubectl --context kind-foodlab -n foodlab get pods
```

[Ресторан Kubernetes](http://localhost:18080/), [Grafana](http://localhost:13000/), [Prometheus](http://localhost:18090/). Данные Compose и Kubernetes независимы. Удаление kind-кластера удаляет хранящиеся в нём данные.

## Запуск из IntelliJ IDEA

Откройте `backend/pom.xml` как Maven-проект, выберите JDK 21. Точка входа — `backend/src/main/java/ru/foodlab/FoodLabApplication.java`.

Оставьте зависимости в Docker и создайте конфигурацию запуска с переменными:

```text
APP_ROLE=api;SERVER_PORT=8085;KAFKA_SERVERS=localhost:19092
```

[API меню](http://localhost:8085/api/menu), [health](http://localhost:8085/actuator/health). Сайт на 8080 продолжает обращаться к Docker API. Для отладки обращайтесь напрямую к 8085. Роли `worker` и `projector` обрабатывают фоновые задачи и события; они могут оставаться в Docker.

## Адреса сервисов

| Сервис | Адрес | Локальные значения по умолчанию |
|---|---|---|
| Ресторан и нагрузка | http://localhost:8080/ | — |
| RabbitMQ | http://localhost:15672/ | foodlab / foodlab |
| Grafana | http://localhost:3000/ | admin / foodlab |
| Prometheus | http://localhost:9090/targets | — |
| Kafka UI | http://localhost:8081/ | — |
| pgAdmin | http://localhost:5050/ | admin@example.com / foodlab |
| Kibana | http://localhost:5601/ | — |
| Jenkins | http://localhost:8082/ | admin / GITEA_PASSWORD |
| SonarQube | http://localhost:9000/ | admin / admin при первом входе |
| Gitea | http://localhost:3001/ | создаётся через bootstrap-ci.ps1 |

Значения `foodlab` в конфигурациях — публичные локальные значения по умолчанию, а не личные ключи. Порты Compose привязаны к `127.0.0.1`; перед размещением вне локальной машины нужны отдельные настройки доступа и секретов. Jenkins использует Docker socket.

## CI/CD и секреты

```powershell
powershell -ExecutionPolicy Bypass -File scripts/bootstrap-ci.ps1 -Password '<your-local-admin-password>'
```

Bootstrap настраивает локальные Gitea, SonarQube и Jenkins. Токен Sonar хранится только в игнорируемом `.env`. Формат переменных приведён в `.env.example`; реальные значения не коммитьте. После настройки отправьте исходники в локальный Gitea-репозиторий согласно выводу скрипта. Проверки веток и PR запускаются Jenkins; CD выполняется для `main`. Это локальный pipeline, размещение исходников на GitHub само по себе не настраивает GitHub webhooks.

## Проверки и нагрузка

```powershell
mvn -f backend/pom.xml clean verify
powershell -ExecutionPolicy Bypass -File scripts/smoke.ps1
powershell -ExecutionPolicy Bypass -File scripts/smoke.ps1 -BaseUrl http://localhost:18080
powershell -ExecutionPolicy Bypass -File scripts/load.ps1 -Rate 1000 -Duration 30
```

Testcontainers требует Docker. Профиль нагрузки `mixed`: 80% меню, 10% оплат и 10% запросов заказов. Цель — 1000 RPS; результат зависит от ресурсов, прогрева и фоновой обработки. Сохранённые измерения и условия приведены в [отчёте](docs/VALIDATION.md), методика — в [PERFORMANCE.md](docs/PERFORMANCE.md).

## Документация

- [Архитектура](docs/ARCHITECTURE.md) и [API](docs/API.md)
- [Kubernetes](docs/KUBERNETES.md) и [CI/CD](docs/CI-CD.md)
- [Наблюдаемость](docs/OBSERVABILITY.md) и [нагрузка](docs/PERFORMANCE.md)
- [Диагностика](docs/TROUBLESHOOTING.md)

Исходники: `backend/`, `frontend/`, `loadlab/`. Инфраструктура: `compose.yml`, `infra/`, `k8s/`. Автоматизация: `scripts/`, `Jenkinsfile`.
