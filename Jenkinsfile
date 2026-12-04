// PR проверяется вместе с target branch (Gitea discovery strategy=merge). Деплой — только main.
pipeline {
  agent any
  options { disableConcurrentBuilds(); timeout(time: 35, unit: 'MINUTES'); buildDiscarder(logRotator(numToKeepStr: '10')) }
  environment { DOCKER_HOST = 'unix:///var/run/docker.sock'; TESTCONTAINERS_HOST_OVERRIDE = 'host.docker.internal' }
  stages {
    stage('Checkout') { steps { checkout scm; script { env.IMAGE_TAG = "ci-${env.GIT_COMMIT.take(12)}-${env.BUILD_NUMBER}" } } }
    stage('Unit + PostgreSQL integration tests') {
      steps { sh 'mvn -B -f backend/pom.xml clean verify' }
      post { always { junit 'backend/target/surefire-reports/*.xml,backend/target/failsafe-reports/*.xml' } }
    }
    stage('SonarQube + Quality Gate') {
      steps {
        withSonarQubeEnv('LocalSonar') {
          // Community Build проверяет PR как отдельный проект; native PR decoration требует платной редакции.
          // Для main общий projectKey=foodlab, для PR/ветки отдельный, чтобы main не перезаписывался.
          script { env.SONAR_KEY = env.BRANCH_NAME == 'main' ? 'foodlab' : "foodlab-${env.BRANCH_NAME.replaceAll('[^a-zA-Z0-9_-]', '-')}" }
          sh 'mvn -B -f backend/pom.xml org.sonarsource.scanner.maven:sonar-maven-plugin:5.2.0.4988:sonar -Dsonar.projectKey=$SONAR_KEY -Dsonar.qualitygate.wait=true -Dsonar.qualitygate.timeout=300'
        }
      }
    }
    stage('Build immutable images') {
      steps {
        sh '''docker build -t foodlab/backend:$IMAGE_TAG backend
docker build -t foodlab/web:$IMAGE_TAG frontend
docker build -t foodlab/loadlab:$IMAGE_TAG loadlab'''
      }
    }
    stage('Local Kubernetes rollout') {
      when { allOf { branch 'main'; not { changeRequest() } } }
      steps {
        sh '''kind get kubeconfig --name foodlab --internal > kubeconfig
export KUBECONFIG="$WORKSPACE/kubeconfig"
kubectl -n foodlab create configmap app-env --from-env-file=k8s/app.env --dry-run=client -o yaml | kubectl apply -f -
kind load docker-image foodlab/backend:$IMAGE_TAG foodlab/web:$IMAGE_TAG foodlab/loadlab:$IMAGE_TAG --name foodlab
kubectl -n foodlab set image deployment/api app=foodlab/backend:$IMAGE_TAG
kubectl -n foodlab set image deployment/worker app=foodlab/backend:$IMAGE_TAG
kubectl -n foodlab set image deployment/projector app=foodlab/backend:$IMAGE_TAG
kubectl -n foodlab set image deployment/web web=foodlab/web:$IMAGE_TAG
kubectl -n foodlab set image deployment/loadlab loadlab=foodlab/loadlab:$IMAGE_TAG
for app in api worker projector web loadlab; do kubectl -n foodlab rollout status deployment/$app --timeout=300s; done
python3 scripts/smoke.py http://foodlab-control-plane:30080
python3 scripts/perf-cli.py http://foodlab-control-plane:30080 1000 30 mixed --warmup'''
      }
    }
  }
  post {
    always { archiveArtifacts artifacts: 'backend/target/site/jacoco/**,reports/*.json', allowEmptyArchive: true }
    failure {
      script {
        if (env.BRANCH_NAME == 'main' && fileExists('kubeconfig')) {
          // Провал smoke/perf после deploy откатывает только образ, схема Flyway должна быть совместимой.
          sh 'export KUBECONFIG="$WORKSPACE/kubeconfig"; for app in api worker projector web loadlab; do kubectl -n foodlab rollout undo deployment/$app || true; done'
        }
      }
    }
  }
}
