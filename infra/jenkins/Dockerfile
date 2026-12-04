# Docker socket используется только локальным доверенным Jenkins. Не открывайте этот стенд наружу.
FROM maven:3.9.9-eclipse-temurin-21 AS maven
FROM docker:28-cli AS dockercli
FROM grafana/k6:1.3.0 AS k6
FROM jenkins/jenkins:2.528.1-lts-jdk21
USER root
RUN apt-get update && apt-get install -y --no-install-recommends curl python3 && rm -rf /var/lib/apt/lists/*
COPY --from=dockercli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=dockercli /usr/local/libexec/docker/cli-plugins /usr/local/lib/docker/cli-plugins
COPY --from=maven /usr/share/maven /opt/maven
ENV PATH="/opt/maven/bin:${PATH}"
RUN curl -fsSL https://kind.sigs.k8s.io/dl/v0.30.0/kind-linux-amd64 -o /usr/local/bin/kind && chmod +x /usr/local/bin/kind \
 && curl -fsSL https://dl.k8s.io/release/v1.34.0/bin/linux/amd64/kubectl -o /usr/local/bin/kubectl && chmod +x /usr/local/bin/kubectl
COPY plugins.txt /usr/share/jenkins/ref/plugins.txt
RUN jenkins-plugin-cli --plugin-file /usr/share/jenkins/ref/plugins.txt
# Генератор CI вне pod приложения: сбор JSON/SSE метрик не должен отнимать его CPU budget.
COPY --from=k6 /usr/bin/k6 /usr/local/bin/k6
