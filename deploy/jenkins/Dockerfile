FROM docker:29.2.0-cli AS docker-cli
FROM node:24.22.1-bookworm-slim AS node-tools
FROM maven:3.9.12-eclipse-temurin-21@sha256:c3c9d3ac4ce8431a3995c0318b8d390f448e693dd4fabc16e9b68d2e1f3d7b46 AS maven

FROM jenkins/jenkins:2.580.3-lts-jdk21
USER root
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=maven /usr/share/maven /opt/maven
COPY --from=node-tools /usr/local/bin/node /usr/local/bin/node
COPY --from=node-tools /usr/local/lib/node_modules/npm /opt/npm
ENV PATH="/opt/maven/bin:${PATH}"
ARG HELM_VERSION=4.3.2
ARG KUBECTL_VERSION=1.35.0
RUN set -eu; \
    apt-get update; apt-get install -y --no-install-recommends python3 jq; rm -rf /var/lib/apt/lists/*; \
    ln -s /opt/npm/bin/npm-cli.js /usr/local/bin/npm; \
    ln -s /opt/npm/bin/npx-cli.js /usr/local/bin/npx; \
    arch="$(dpkg --print-architecture)"; cd /tmp; \
    curl -fSsLO "https://dl.k8s.io/release/v${KUBECTL_VERSION}/bin/linux/${arch}/kubectl"; \
    curl -fSsLO "https://dl.k8s.io/release/v${KUBECTL_VERSION}/bin/linux/${arch}/kubectl.sha256"; \
    printf '%s  kubectl\n' "$(cat kubectl.sha256)" | sha256sum --check; \
    install kubectl /usr/local/bin/kubectl; \
    helm_file="helm-v${HELM_VERSION}-linux-${arch}.tar.gz"; \
    curl -fSsLO "https://get.helm.sh/${helm_file}"; \
    curl -fSsLO "https://get.helm.sh/${helm_file}.sha256sum"; \
    sha256sum --check "${helm_file}.sha256sum"; \
    tar xzf "${helm_file}"; install "linux-${arch}/helm" /usr/local/bin/helm; \
    rm -rf kubectl kubectl.sha256 "${helm_file}" "${helm_file}.sha256sum" "linux-${arch}"
USER jenkins
RUN jenkins-plugin-cli --plugins workflow-aggregator:608.v67378e9d3db_1 git:5.11.0 junit:1458.1460.vd53b_087eeb_2c pipeline-model-definition:2.2293.v6e7193cec599
COPY init.groovy /usr/share/jenkins/ref/init.groovy.d/railguard.groovy
