pipeline {
    agent { label 'linux-docker' }

    options {
        skipDefaultCheckout()
        disableConcurrentBuilds()
        timeout(time: 40, unit: 'MINUTES')
    }

    triggers {
        pollSCM('H/2 * * * *')
    }

    parameters {
        choice(name: 'RELEASE_ACTION', choices: ['verify', 'publish', 'deploy'],
               description: 'Verify locally, publish the tested image, or publish and deploy it to Render.')
        string(name: 'RENDER_SERVICE_ID', defaultValue: '', trim: true,
               description: 'Image-backed Render web service ID. Required for deploy.')
    }

    environment {
        IMAGE_REPOSITORY = 'ghcr.io/hkbharti/cpu-scheduling-visualizer'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                script {
                    def automaticDeploy = env.BRANCH_NAME == 'v2' &&
                        !currentBuild.getBuildCauses('hudson.triggers.SCMTrigger$SCMTriggerCause').isEmpty()
                    env.REQUESTED_RELEASE_ACTION = automaticDeploy ? 'deploy' : params.RELEASE_ACTION
                    if (automaticDeploy) {
                        env.RENDER_SERVICE_ID = 'srv-dcgcak29lscs73cb3ts0'
                    }
                    if (env.REQUESTED_RELEASE_ACTION != 'verify' && env.BRANCH_NAME != 'v2') {
                        error('Publishing and deployment are allowed only from v2.')
                    }
                    if (env.REQUESTED_RELEASE_ACTION == 'deploy' && !env.RENDER_SERVICE_ID) {
                        error('Set RENDER_SERVICE_ID for a Render deployment.')
                    }
                    echo "Release action: ${env.REQUESTED_RELEASE_ACTION}"
                    def revision = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
                    env.LOCAL_IMAGE = "cpu-scheduling-visualizer-ci:${revision}-${env.BUILD_NUMBER}"
                    env.PUBLISHED_IMAGE = "${env.IMAGE_REPOSITORY}:${revision}-${env.BUILD_NUMBER}"
                }
            }
        }

        stage('Test') {
            steps {
                sh 'mvn -B -ntp clean verify'
            }
            post {
                always {
                    junit testResults: 'target/surefire-reports/TEST-*.xml'
                }
            }
        }

        stage('Build image') {
            steps {
                sh '''
                    docker build --pull --platform linux/amd64 \
                        --label "org.opencontainers.image.revision=$(git rev-parse HEAD)" \
                        --label "org.opencontainers.image.source=https://github.com/hkbharti/cpu_scheduling_algo_visualizer" \
                        --tag "$LOCAL_IMAGE" .
                '''
            }
        }

        stage('Smoke-test container') {
            steps {
                sh '''#!/usr/bin/env bash
set -euo pipefail
container=$(docker run --detach --env PORT=10000 --publish 127.0.0.1::10000 "$LOCAL_IMAGE")
trap 'docker rm --force "$container" >/dev/null' EXIT
address=$(docker port "$container" 10000/tcp)
if ! bash scripts/smoke-test.sh "http://$address"; then
    docker logs "$container" >&2
    exit 1
fi
'''
            }
        }

        stage('Publish verified image') {
            when {
                allOf {
                    branch 'v2'
                    expression { env.REQUESTED_RELEASE_ACTION in ['publish', 'deploy'] }
                }
            }
            steps {
                withCredentials([usernamePassword(credentialsId: 'ghcr-publisher',
                                                   usernameVariable: 'REGISTRY_USER',
                                                   passwordVariable: 'REGISTRY_TOKEN')]) {
                    sh '''#!/usr/bin/env bash
set -euo pipefail
export DOCKER_CONFIG
DOCKER_CONFIG=$(mktemp -d)
trap 'rm -rf -- "$DOCKER_CONFIG"' EXIT
printf '%s' "$REGISTRY_TOKEN" | docker login ghcr.io --username "$REGISTRY_USER" --password-stdin
docker tag "$LOCAL_IMAGE" "$PUBLISHED_IMAGE"
docker push "$PUBLISHED_IMAGE" | tee target/docker-push.log
digest=$(awk '$2 == "digest:" {print $3}' target/docker-push.log)
if [[ ! $digest =~ ^sha256:[0-9a-f]{64}$ ]]; then
    echo 'The registry did not return a valid image digest.' >&2
    exit 1
fi
printf '%s@%s\n' "$IMAGE_REPOSITORY" "$digest" > target/release-image.txt
'''
                }
                archiveArtifacts artifacts: 'target/release-image.txt', fingerprint: true
            }
        }

        stage('Deploy to Render') {
            when {
                allOf {
                    branch 'v2'
                    expression { env.REQUESTED_RELEASE_ACTION == 'deploy' }
                }
            }
            steps {
                withCredentials([string(credentialsId: 'render-api-key', variable: 'RENDER_API_KEY')]) {
                    sh '''
                        set +x
                        python3 scripts/deploy-render.py "$(cat target/release-image.txt)" > target/render-url.txt
                    '''
                }
                sh 'bash scripts/smoke-test.sh "$(cat target/render-url.txt)"'
            }
        }
    }

    post {
        cleanup {
            sh '''
                if [ -n "${PUBLISHED_IMAGE:-}" ]; then docker image rm "$PUBLISHED_IMAGE" || true; fi
                if [ -n "${LOCAL_IMAGE:-}" ]; then docker image rm "$LOCAL_IMAGE" || true; fi
            '''
        }
    }
}
