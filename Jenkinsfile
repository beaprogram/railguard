pipeline {
  agent any
  options { disableConcurrentBuilds(); skipDefaultCheckout(); timeout(time: 40, unit: 'MINUTES') }
  environment {
    DOCKER_BUILDKIT = '0'
    RG_IMAGE_REPOSITORY = 'localhost:5051/railguard/app'
  }
  stages {
    stage('Checkout') {
      steps {
        deleteDir()
        script {
          if (env.CI_SOURCE_BUNDLE) {
            sh 'git clone --branch pipeline-seed "$CI_SOURCE_BUNDLE" .'
          } else {
            checkout scm
          }
        }
        sh 'git log -1 --format="SOURCE|%H|%ct"'
      }
    }
    stage('Build') {
      steps {
        sh 'mvn -B -ntp -DskipTests package'
        sh 'cd frontend && npm ci --no-audit --no-fund && npm run build'
        sh 'helm lint deploy/helm --set image.digest=sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
      }
    }
    stage('Unit Tests') {
      steps {
        sh 'mvn -B -ntp test'
        sh 'cd frontend && npm test'
      }
      post { always { junit '**/target/surefire-reports/TEST-*.xml' } }
    }
    stage('Integration Tests') {
      steps { sh 'mvn -B -ntp -P oracle-it -Dtest=NoUnitTests -Dsurefire.failIfNoSpecifiedTests=false verify' }
      post { always { junit '**/target/failsafe-reports/TEST-*.xml' } }
    }
    stage('Build Images') {
      steps {
        sh '''
          set -eu
          revision=$(git rev-parse --short=12 HEAD)
          image="$RG_IMAGE_REPOSITORY:$revision"
          docker build --label "org.opencontainers.image.revision=$(git rev-parse HEAD)" -t "$image" .
          docker push "$image" > push.log
          cat push.log
          awk '$2 == "digest:" {print $3}' push.log > image-digest.txt
          test -s image-digest.txt
        '''
        script { env.RG_IMAGE_DIGEST = readFile('image-digest.txt').trim() }
        archiveArtifacts artifacts: 'image-digest.txt', fingerprint: true
      }
    }
    stage('Deploy Dev') { steps { sh 'deploy/jenkins/promote.sh dev' } }
    stage('Smoke Test Dev') { steps { sh 'deploy/jenkins/smoke.sh dev' } }
    stage('Deploy QA') { steps { sh 'deploy/jenkins/promote.sh qa' } }
    stage('Smoke Test QA') { steps { sh 'deploy/jenkins/smoke.sh qa' } }
    stage('Manual Approval') {
      steps {
        timeout(time: 15, unit: 'MINUTES') {
          input id: 'promote', message: 'Promote the tested image digest to the local prod namespace?'
        }
      }
    }
    stage('Deploy Prod') {
      steps {
        sh 'deploy/jenkins/promote.sh prod && deploy/jenkins/smoke.sh prod'
        sh 'printf "PROMOTED|%s|%s|%s\\n" "$(git rev-parse HEAD)" "$RG_IMAGE_DIGEST" "$(date +%s)"'
      }
    }
  }
}
