// nextrole pipeline: tests what changed, makes the images, deploys them to this PC's cluster.
// The steps are in deploy/jenkins/ci.sh, so they also run by hand. The build pod (label
// nextrole-build) is set in deploy/jenkins/values.yaml: JDK 21, Maven, Helm, git, the Docker socket.
pipeline {
  agent { label 'nextrole-build' }
  options {
    disableConcurrentBuilds()
    timeout(time: 40, unit: 'MINUTES')
    timestamps()
    buildDiscarder(logRotator(numToKeepStr: '20'))
  }
  stages {
    stage('Changes') {
      steps {
        script {
          // Since the last green build of this branch; every service when there is none
          env.SERVICES = sh(returnStdout: true,
            script: "bash deploy/jenkins/ci.sh changed ${env.GIT_PREVIOUS_SUCCESSFUL_COMMIT ?: ''}").trim()
          echo "Services : ${env.SERVICES ?: 'aucun'}"
        }
      }
    }
    stage('Build and test') {
      when { expression { return env.SERVICES ? true : false } }
      steps {
        sh 'bash deploy/jenkins/ci.sh build $SERVICES'
      }
      post {
        always {
          junit allowEmptyResults: true, testResults: '**/target/surefire-reports/*.xml'
        }
      }
    }
    stage('Deploy') {
      when {
        allOf {
          branch 'main'
          expression { return env.SERVICES ? true : false }
        }
      }
      steps {
        sh 'bash deploy/jenkins/ci.sh deploy $SERVICES'
      }
    }
  }
}
