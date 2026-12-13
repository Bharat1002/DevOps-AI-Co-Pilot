pipeline {
  agent any

  options {
    timestamps()
    timeout(time: 30, unit: 'MINUTES')
    disableConcurrentBuilds()
    buildDiscarder(logRotator(numToKeepStr: '20'))
  }

  environment {
    REGISTRY         = "${env.DOCKER_REGISTRY_URL ?: 'localhost:5000'}"
    GITLEAKS_IMAGE   = 'zricethezav/gitleaks:v8.24.2'
    TRIVY_IMAGE      = 'aquasec/trivy:0.59.1'
    HADOLINT_IMAGE   = 'hadolint/hadolint:v2.12.0-alpine'
    GIT_SHORT_SHA    = "${env.GIT_COMMIT ? env.GIT_COMMIT.take(12) : env.BUILD_NUMBER}"
  }

  stages {
    stage('Checkout') {
      steps {
        checkout scm
      }
    }

    stage('Secret & Dockerfile Static Gates') {
      parallel {
        stage('Gitleaks Secret Scan') {
          steps {
            sh """
              docker run --rm -v "\$(pwd):/repo:ro" ${GITLEAKS_IMAGE} \
                detect --source=/repo --config=/repo/.gitleaks.toml --no-git --redact --exit-code 1
            """
          }
        }

        stage('Hadolint Dockerfile Lint') {
          steps {
            sh """
              for df in backend/Dockerfile ai-service/Dockerfile frontend/Dockerfile sample-app/Dockerfile; do
                echo "Linting \${df}..."
                docker run --rm -i ${HADOLINT_IMAGE} hadolint --failure-threshold error - < "\${df}"
              done
            """
          }
        }
      }
    }

    stage('Build & Test Services') {
      parallel {
        stage('Backend (Spring Boot + Testcontainers)') {
          steps {
            dir('backend') {
              sh 'chmod +x mvnw && ./mvnw -B test'
            }
          }
        }

        stage('AI Service (Pytest + Golden Evals)') {
          steps {
            dir('ai-service') {
              sh """
                python3 -m venv .ci-venv
                .ci-venv/bin/pip install --no-cache-dir -e '.[dev]'
                .ci-venv/bin/pytest -v
                .ci-venv/bin/python evals/run_evals.py
              """
            }
          }
        }

        stage('Frontend (Typecheck + Vitest + Build)') {
          steps {
            dir('frontend') {
              sh """
                npm ci --no-audit --no-fund || npm install --no-audit --no-fund
                npm run typecheck
                npm test
                npm run build
              """
            }
          }
        }
      }
    }

    stage('Build Container Images') {
      steps {
        sh """
          docker build -t ${REGISTRY}/copilot-backend:${GIT_SHORT_SHA} ./backend
          docker build -t ${REGISTRY}/copilot-ai-service:${GIT_SHORT_SHA} ./ai-service
          docker build -t ${REGISTRY}/copilot-frontend:${GIT_SHORT_SHA} ./frontend
        """
      }
    }

    stage('Trivy Critical CVE Scan') {
      steps {
        sh """
          for svc in copilot-backend copilot-ai-service copilot-frontend; do
            echo "Scanning ${REGISTRY}/\${svc}:${GIT_SHORT_SHA}..."
            docker run --rm -v /var/run/docker.sock:/var/run/docker.sock ${TRIVY_IMAGE} \
              image --exit-code 1 --severity CRITICAL --ignore-unfixed --no-progress \
              "${REGISTRY}/\${svc}:${GIT_SHORT_SHA}"
          done
        """
      }
    }

    stage('Publish Images') {
      when {
        branch 'main'
      }
      steps {
        sh """
          docker push ${REGISTRY}/copilot-backend:${GIT_SHORT_SHA}
          docker push ${REGISTRY}/copilot-ai-service:${GIT_SHORT_SHA}
          docker push ${REGISTRY}/copilot-frontend:${GIT_SHORT_SHA}
        """
      }
    }
  }

  post {
    always {
      cleanWs(deleteDirs: true, notFailBuild: true)
    }
  }
}
