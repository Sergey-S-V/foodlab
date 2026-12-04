# Kubernetes на этой машине

kind создаёт Kubernetes node внутри Docker container. Отдельный физический сервер и Docker Desktop Kubernetes не нужны. `.tools/kind.exe` загружается с официального сайта. Версии kind/node зафиксированы в скрипте.

```powershell
powershell -ExecutionPolicy Bypass -File scripts/k8s-up.ps1 -Observe
kubectl --context kind-foodlab -n foodlab get pods,svc,pvc
```

`core.yml`: PostgreSQL, Redis, RabbitMQ, ZooKeeper и Kafka — StatefulSets с persistent volumes; API/worker/projector/web/loadlab — Deployments. PostgreSQL мигрируется Flyway при запуске Spring. Одновременные старты координируются Flyway lock. Kind storage provisioner выдаёт local PVC: они живут внутри node container и не являются backup на внешнем диске.

Kubernetes не имеет Compose `depends_on`. PostgreSQL/Kafka readiness может появиться позже приложения. Deployment перезапускает упавшие процессы; startupProbe допускает до 5 минут и не вмешивается в миграцию. `kafka-init` Job гарантирует создание topic после запуска broker, поскольку KafkaAdmin приложения делает первую попытку при старте. Service Kafka публикует неготовые endpoints, чтобы advertised hostname не создавал readiness deadlock. `enableServiceLinks=false` устраняет конфликт служебного `KAFKA_PORT` с Confluent startup script. На медленном первом скачивании образов ждите состояния pod и смотрите Events.

## URL

| Страница | URL |
|---|---|
| Ресторан / нагрузка | http://localhost:18080 |
| RabbitMQ | http://localhost:15673 |
| Grafana (после `-Observe`) | http://localhost:13000/d/foodlab/foodlab |
| Prometheus | http://localhost:18090/targets |
| Kubernetes Pods API | http://localhost:8001/api/v1/namespaces/foodlab/pods |

Последний URL работает после `scripts/k8s-browser.ps1`: он запускает скрытый loopback proxy и сохраняет PID в `.tools/proxy.pid`. Альтернатива — `kubectl --context kind-foodlab proxy --port=8001` в отдельном терминале. Это браузерный JSON API, не Kubernetes Dashboard. Вкладка «Инструменты» веб-приложения изначально ссылается на Compose URLs; для kind используйте адреса этой таблицы.

## Пробы и ресурсы

- readiness снимает pod с обслуживания, пока приложение не готово;
- liveness перезапускает зависший процесс;
- startupProbe не позволяет liveness убить медленно стартующий процесс;
- requests помогают scheduler распределить ресурсы; limits ограничивают память;
- API PDB сохраняет минимум одну replica при добровольной эвакуации;
- отсутствие CPU limits у Java допускает использование свободного CPU для нагрузки без artificial throttling.

В локальном kind один node, поэтому StatefulSets не обеспечивают отказоустойчивость узла. Данные переживут удаление pod, но не удаление кластера.

## Полезные команды

```powershell
kubectl --context kind-foodlab -n foodlab logs deployment/worker --tail=100
kubectl --context kind-foodlab -n foodlab describe pod <pod-name>
kubectl --context kind-foodlab -n foodlab get events --sort-by=.metadata.creationTimestamp
kubectl --context kind-foodlab -n foodlab scale deployment/api --replicas=3
kubectl --context kind-foodlab -n foodlab rollout history deployment/api
kubectl --context kind-foodlab -n foodlab rollout undo deployment/api
# SQL через pod:
kubectl --context kind-foodlab -n foodlab exec postgres-0 -- psql -U foodlab -c 'select status,count(*) from orders group by status;'
# Просмотр очередей:
kubectl --context kind-foodlab -n foodlab exec rabbitmq-0 -- rabbitmqctl list_queues name messages_ready messages_unacknowledged
```

`kubectl top` требует metrics-server, который не включён в минимальный kind. JVM metrics доступны в Prometheus, а `docker stats foodlab-control-plane` показывает node целиком. HPA не поставляется: начните с ручного scaling и измерений; затем установите metrics-server и HPA как упражнение.

## Деплой через Jenkins

Bootstrap подключает Jenkins container к Docker network `kind`. `kind get kubeconfig --internal` даёт внутренний API hostname, доступный Jenkins. Код создаёт образ с tag, содержащим commit SHA и build number; `kind load docker-image` копирует его в node. Registry для полностью локального CD не нужен.

Не запускайте `kubectl apply -f core.yml` после CI, если хотите сохранить образ CI: манифест задаёт `:local` и вернёт Deployment к исходному образу. Для обновления наблюдаемости используйте отдельный `k8s-observe.ps1`.

## Остановка и очистка

Для обычной остановки всего стенда используйте `scripts/stop-all.ps1`, для повторного запуска — `scripts/resume-all.ps1`. Они останавливают/запускают существующий Docker container узла kind, сохраняя PVC и текущие CI-образы. Docker Desktop должен работать. Скрипт повторного запуска не применяет `core.yml` и не меняет развёрнутые версии приложения.

Для временной остановки можно масштабировать stateless Deployment до 0; инфраструктура остаётся доступна. Удаление kind-кластера через `.tools/kind.exe delete cluster --name foodlab` удаляет локальные Kubernetes volumes и данные. Выполняйте только для намеренного сброса. Скрипты проекта сами кластер не удаляют.

Полный ELK и Jenkins/SonarQube предусмотрены через Compose, а Kubernetes monitoring — Prometheus/Grafana/Tempo. JSON файлы pod в `emptyDir` доступны через kubectl exec, stdout через kubectl logs; Compose Kibana индексирует Compose сервисы. Для централизованного сбора Kubernetes-логов можно подключить Fluent Bit или OTel Collector.
