# Полный локальный цикл CI/CD

## Подготовка

1. Запустите `scripts/k8s-up.ps1 -Observe`: namespace, DB/brokers и приложения должны быть готовы.
2. Запустите `scripts/bootstrap-ci.ps1`. Он поднимает Gitea/Sonar, создаёт локального пользователя/repository, генерирует Sonar token и сохраняет его в игнорируемый `.env`, поднимает Jenkins с Configuration as Code и подключает container к сети kind.
3. Инициализируйте Git, сделайте commit и push в локальный репозиторий по командам bootstrap. В браузере Gitea добавьте branch protection для main: требовать успешный Jenkins status и review, если хотите моделировать командную работу.

Если Git уже существует, **не** делайте `git init -b main` повторно. Проверьте текущую ветку и добавьте remote `local` только если его нет. Никогда не сохраняйте credentials в commit/remote URL; Git спросит username/password. Все файлы `.env`, `.tools`, build reports исключены из Git.

Jenkins автоматически конфигурирует job `foodlab` и периодически сканирует repository раз в минуту. Первое сканирование до появления repository/main может выдавать предупреждение: после push нажмите «Scan Multibranch Pipeline Now» или дождитесь следующего scan.

## Проверка при pull/merge request

Gitea использует термин Pull Request; это тот же процесс, что Merge Request в GitLab. Создайте ветку, сделайте небольшое изменение и откройте PR в Gitea. Branch source обнаруживает PR внутри того же repository; strategyId=1 проверяет PR с объединением target branch. В Jenkins появится `PR-N`.

Код пайплайна выполняет:

1. Checkout выбранного commit/merge candidate.
2. `mvn clean verify`: расчёты, REST/валидация, кеши/TTL, ошибки broker acknowledgments и интеграционные тесты с PostgreSQL Testcontainers; JUnit result публикуется в Jenkins.
3. JaCoCo XML, SonarScanner, ожидание Quality Gate. Quality gate wait встроен в scanner; webhook Sonar для `waitForQualityGate` не нужен.
4. Docker build трёх application images с tag commit+build.
5. Для main: runtime ConfigMap из `k8s/app.env`, image load в kind, set image для ролей, rollout status, HTTP readiness, заказ до DELIVERED, двухминутный прогрев свежих JVM при целевой интенсивности и k6 1000 RPS mixed. Холодная фаза и measured phase сохраняются отдельно. Генератор CI запускается процессом Jenkins вне kind pod; используется тот же `loadlab/test.js`, без дорогого raw JSON потока. Во время CI смотрите HTTP/JVM/очереди в Grafana; клиентские итоговые метрики — в Jenkins artifacts.
6. Если шаг после deployment провалился, rollout undo возвращает предыдущее Deployment revision.

PR не разворачивается в общий kind. Его build и static analysis всё равно проходят. Добавление отдельного namespace preview на PR — упражнение.

## SonarQube Community

Native PR/branch analysis и decoration не входят в используемую бесплатную редакцию. Поэтому PR анализируется как отдельный Sonar project `foodlab-PR-N`, main — `foodlab`. Это реальная проверка кода и gate, но не pretend native PR integration. Coverage передаётся через `target/site/jacoco/jacoco.xml`.

По умолчанию действует Sonar way gate. В Sonar UI можно назначить более строгий gate/coverage. Текущее покрытие сконцентрировано на расчётах, транзакциях, конкурентной оплате и state machine, не на каждом автоконфигурационном методе. Не ослабляйте gate, чтобы просто сделать pipeline зелёным: исправляйте замечания и добавляйте содержательные проверки.

Токен не выводится bootstrap в stdout. Если вы изменили Sonar admin password до bootstrap, сгенерируйте user token вручную и сохраните `SONAR_TOKEN=...` в `.env`, затем повторите bootstrap. Базовый `admin/admin` использован только для первого локального provision. Sonar token имеет права администратора локального instance; для развития стенда создайте отдельный CI service user с меньшими правами.

## Testcontainers в Jenkins

Jenkins container имеет Docker CLI и socket. Testcontainers создаёт PostgreSQL соседним container на том же Docker engine; `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` указывает, как Jenkins достигает опубликованного random port. На Docker Desktop этот hostname есть; на обычном Linux добавьте `extra_hosts: ["host.docker.internal:host-gateway"]` к Jenkins.

Jenkins работает root для доступа к socket и сборки. Это доверенная **локальная** лаборатория: доступ к Docker socket практически равен доступу к host. Не запускайте PR из чужих fork/untrusted repository и не открывайте Jenkins наружу. Плагины устанавливаются из официального Jenkins update center; их версии на первом build динамические. Для воспроизводимого долгоживущего стенда экспортируйте установленные версии в `plugins.txt` с `plugin:version`.

## Проверка rollback

После успешного main deploy создайте изменение, которое ломает smoke/perf. Unit/static gate должны ловить часть таких ошибок до CD. Если они прошли, post-deploy gate провалится и Jenkins вызовет rollout undo для пяти deployments. Проверьте `kubectl rollout history`. Изменения схемы Flyway при этом автоматически **не** откатываются: migrations должны соблюдать expand/contract и обратную совместимость.

Откат предыдущего образа не гарантирует удаление записей теста или внешних side effects. В стенде нет реальных платежей, но заказы и результаты сохранены. Продвинутый вариант — canary namespace, миграции отдельным Job и promotion только после SLO.
