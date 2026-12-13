# syntax=docker/dockerfile:1.7

FROM jenkins/jenkins:lts-jdk25

USER root

# Install static Docker CLI + curl/jq/openssl for builds & signed copilotNotify callbacks
ARG DOCKER_CLI_VERSION=27.5.1
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl jq openssl \
    && curl -fsSL "https://download.docker.com/linux/static/stable/x86_64/docker-${DOCKER_CLI_VERSION}.tgz" \
       | tar -xz -C /tmp \
    && mv /tmp/docker/docker /usr/local/bin/docker \
    && rm -rf /tmp/docker /var/lib/apt/lists/*

# Pre-bake local Git repo for copilot-shared-lib (100% offline-capable)
COPY shared-lib /opt/copilot-shared-lib
RUN git config --system --add safe.directory '*' \
    && git config --global user.email "copilot@local" \
    && git config --global user.name "Copilot Seed" \
    && git -C /opt/copilot-shared-lib init -b main \
    && git -C /opt/copilot-shared-lib add -A \
    && git -C /opt/copilot-shared-lib commit -m "seed copilot-shared-lib" \
    && chown -R jenkins:jenkins /opt/copilot-shared-lib

# JCasC configuration, init scripts & pinned plugins
COPY casc.yaml /usr/share/jenkins/ref/casc.yaml
COPY plugins.txt /usr/share/jenkins/ref/plugins.txt
COPY init.groovy.d /usr/share/jenkins/ref/init.groovy.d
RUN chown -R jenkins:jenkins /usr/share/jenkins/ref

USER jenkins
RUN jenkins-plugin-cli --plugin-file /usr/share/jenkins/ref/plugins.txt

ENV CASC_JENKINS_CONFIG=/usr/share/jenkins/ref/casc.yaml \
    JAVA_OPTS="-Xmx1024m -Djenkins.install.runSetupWizard=false -Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true"
