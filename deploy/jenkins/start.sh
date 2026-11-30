#!/usr/bin/env bash
set -euo pipefail
: "${DOCKER_CONTEXT:?Set the isolated Docker context}"
: "${KUBECONFIG:?Provide the dedicated kind kubeconfig}"
: "${RAILGUARD_JENKINS_PASSWORD:?Export a private password for the local operator}"
revision=${1:-HEAD}
image=railguard-jenkins:2.580.3
seed=$(mktemp -d)
trap 'rm -rf "$seed"' EXIT
git init -q --bare "$seed/git"
git --git-dir="$seed/git" fetch -q "$PWD" "$revision:refs/heads/pipeline-seed"
git --git-dir="$seed/git" bundle create "$seed/source.bundle" refs/heads/pipeline-seed
rm -rf "$seed/git"
git show "$revision:Jenkinsfile" > "$seed/Jenkinsfile"
kind get kubeconfig --name railguard --internal > "$seed/kubeconfig"
docker build -t "$image" deploy/jenkins
socket_group=$(docker run --rm -v /var/run/docker.sock:/railguard-docker.sock --entrypoint stat "$image" -c '%g' /railguard-docker.sock)
docker create --name railguard-jenkins --network kind --group-add "$socket_group" \
  -p 127.0.0.1:8084:8080 -v /var/run/docker.sock:/var/run/docker.sock \
  --env-file "${KUBECONFIG}.endpoints" \
  -e RAILGUARD_JENKINS_PASSWORD -e JAVA_OPTS='-Djenkins.install.runSetupWizard=false -Xmx512m' \
  -e KUBECONFIG=/var/jenkins_home/seed/kubeconfig \
  -e CI_SOURCE_BUNDLE=/var/jenkins_home/seed/source.bundle "$image"
chmod 755 "$seed"
chmod 644 "$seed/kubeconfig"
docker cp "$seed" railguard-jenkins:/var/jenkins_home/seed
docker start railguard-jenkins
echo 'Open http://127.0.0.1:8084. Sign in as demo-operator and start the railguard job.'
