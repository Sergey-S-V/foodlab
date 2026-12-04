# Диагностика локального запуска

## Сначала состояние

```powershell
docker compose ps
docker compose logs --tail=100 api1 worker projector
docker compose logs --tail=100 kafka rabbitmq postgres
docker stats --no-stream
```

`502 Bad Gateway` первые секунды означает, что Spring ещё стартует; страница сама повторяет загрузку. Постоянный 502: проверьте Java logs, миграцию и доступность DB. При пересоздании API контейнеров Nginx может сохранить старый DNS upstream IP; выполните `docker compose restart web`.

## Память и время первого старта

Основной стенд комфортнее с 4+ CPU и 8 ГБ Docker memory. ELK/Sonar/Jenkins/kind одновременно требуют существенно больше: используйте профили и запускайте тяжёлые tools по необходимости. Первое скачивание Kafka/ELK/Sonar/node — несколько ГБ. Падение exit 137 часто означает OOM; смотрите Docker memory и pod describe.

Сборка Maven в Docker скачивает зависимости один раз на новый Docker cache. На хосте можно быстрее проверить `mvn -f backend/pom.xml verify`. JDK 25 совместим с этой Spring веткой; target release=21. Testcontainers требует работающий Docker.

## Повторный запуск: dependency failed to start

Если после запуска Docker Desktop `docker compose start` сообщает, что Kafka или база остановлены, хотя `docker compose ps` показывает `Up`, Docker может возвращать устаревшее состояние через inspect. Используйте `powershell -ExecutionPolicy Bypass -File scripts/resume-all.ps1`: скрипт запускает существующие контейнеры FoodLab напрямую через `docker start` и проверяет HTTP readiness. Данные и образы сохраняются. Сообщение `Ready: http://localhost:8080` подтверждает готовность API; полный путь заказа проверяет `scripts/smoke.ps1`.

## Брокеры

- Kafka health: `docker compose exec kafka kafka-topics --bootstrap-server kafka:9092 --list`.
- Kafka host clients используют **localhost:19092**, внутри контейнеров **kafka:9092**. Не меняйте advertised listener на localhost для контейнеров.
- Rabbit auth foodlab/foodlab; guest использовать не нужно.
- Заказ PAID и Outbox pending >0: проверьте worker и broker ack.
- READY не движется: проверьте courier.jobs/DLQ.
- Write state меняется, UI нет: проверьте projector и consumer group lag.

## SonarQube

Elasticsearch внутри Sonar может требовать `vm.max_map_count`. В локальном Compose отключены ES bootstrap checks. Если Docker Desktop/WSL всё равно требует настройку, проверьте конкретную ошибку перед изменением WSL kernel settings. Для отдельного обычного Elasticsearch при необходимости выполняйте в Linux VM `sysctl -w vm.max_map_count=262144`; это host setting, а не параметр Java.

База sonar создаётся в `infra/postgres/init.sql` только при **первой** инициализации pg-data. Если volume был создан до добавления этой миграции:

```powershell
docker compose exec postgres psql -U foodlab -c 'CREATE DATABASE sonar OWNER foodlab;'
```

Если она уже есть, повторный CREATE DATABASE закономерно вернёт ошибку. Для ошибочного token обновите `.env` и пересоздайте Jenkins. Публичные simple passwords удобны для лаборатории; реальные credentials в репозиторий не кладите.

## Jenkins

`ConfigurationAsCodeBootFailure`: прочитайте `docker compose logs --tail=150 jenkins`. Убедитесь, что образ содержит plugins.txt и имя Job DSL trait соответствует установленному Gitea plugin. Пример зафиксирован и проверяется через реальные logs при старте.

Repository not found до первого push: выполните bootstrap и push main, затем Scan. Docker/testcontainers connection error: socket и `host.docker.internal`. kind server unavailable: `docker network inspect kind`, Jenkins должен быть в этой сети. Jenkins CD требует ранее созданный namespace/core.

## Kubernetes

`kind create` → `failed to read logs` → `No such container: foodlab-control-plane`: сбой состояния Docker Desktop, ещё до готовности Kubernetes. На этой машине создание узла восстановилось после `docker desktop restart`. Дождитесь завершения команды и успешного `docker info`, затем повторите `scripts/k8s-up.ps1 -Observe -SkipBuild`. Перезапуск Docker временно прерывает все контейнеры; Compose можно восстановить через `scripts/resume-all.ps1` после завершения создания кластера. Удалять volumes для этой ошибки не требуется.

```powershell
kubectl --context kind-foodlab -n foodlab get pods
kubectl --context kind-foodlab -n foodlab describe pod <problem-pod>
kubectl --context kind-foodlab -n foodlab logs <problem-pod> --previous
```

ImagePullBackOff у foodlab image: повторите `kind load docker-image ... --name foodlab`. У внешнего образа проверьте сеть и существование tag. Pending: requests/volume provisioning. CrashLoopBackOff Java до готовности DB/Kafka на первом старте проходит после доступности зависимости; постоянная ошибка требует чтения logs.

При обновлении ConfigMap примонтированной через subPath файл в уже работающем pod сам не обновится: используйте `kubectl rollout restart deployment/prometheus`/grafana/tempo после изменения provisioning.
