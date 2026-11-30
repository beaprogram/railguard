#!/usr/bin/env bash
# Use one dedicated Docker daemon and the kubeconfig produced by kind.
set -euo pipefail
: "${DOCKER_CONTEXT:?Set the isolated Docker context}"
: "${KUBECONFIG:?Set a dedicated kubeconfig file path}"
node_image=kindest/node:v1.35.8@sha256:07b2536e30b803ed61d1677a79df6115f798ce64c80f9e22f6ed45afd09323c0
if ! kind get clusters | grep -qx railguard; then
  kind create cluster --name railguard --image "$node_image" --wait 3m
fi
if ! docker inspect railguard-registry >/dev/null 2>&1; then
  docker run -d --name railguard-registry -p 127.0.0.1:5051:5000 registry:3.0.0
fi
for service in railguard-registry railguard-oracle-1 railguard-s3-1 railguard-archive-validator-1; do
  connected=$(docker inspect -f '{{if index .NetworkSettings.Networks "kind"}}yes{{end}}' "$service")
  if [[ "$connected" != yes ]]; then docker network connect kind "$service"; fi
done
for node in $(kind get nodes --name railguard); do
  docker exec "$node" mkdir -p /etc/containerd/certs.d/localhost:5051
  docker exec -i "$node" tee /etc/containerd/certs.d/localhost:5051/hosts.toml >/dev/null <<'CONFIG'
[host."http://railguard-registry:5000"]
CONFIG
done
ip_of() {
  docker inspect -f '{{(index .NetworkSettings.Networks "kind").IPAddress}}' "$1"
}
oracle=$(ip_of railguard-oracle-1)
s3=$(ip_of railguard-s3-1)
validator=$(ip_of railguard-archive-validator-1)
for stage in dev qa prod; do
  namespace="railguard-$stage"
  schema="railguard_$stage"
  kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -
  if kubectl -n "$namespace" get secret railguard-db >/dev/null 2>&1; then continue; fi
  password="Rg$(openssl rand -hex 16)Ab1"
  docker compose exec -T oracle sqlplus -L -s / as sysdba <<SQL
WHENEVER SQLERROR EXIT FAILURE
ALTER SESSION SET CONTAINER=FREEPDB1;
SET FEEDBACK OFF
CREATE USER IF NOT EXISTS $schema IDENTIFIED BY "$password" QUOTA UNLIMITED ON USERS;
ALTER USER $schema IDENTIFIED BY "$password";
GRANT CREATE SESSION, CREATE TABLE, CREATE PROCEDURE, CREATE SEQUENCE TO $schema;
EXIT
SQL
  # Feed the secret through standard input, so its value is absent from process arguments and files.
  printf '%s\n' \
    "SPRING_DATASOURCE_URL=jdbc:oracle:thin:@//$oracle:1521/FREEPDB1" \
    "SPRING_DATASOURCE_USERNAME=$schema" \
    "SPRING_DATASOURCE_PASSWORD=$password" \
    | kubectl -n "$namespace" create secret generic railguard-db --from-env-file=/dev/stdin
done
docker_gateway=$(docker network inspect kind | jq -r '.[0].IPAM.Config[] | select(.Gateway | contains(":") | not) | .Gateway')
printf '%s\n' "RG_S3_ENDPOINT=http://$s3:9000" \
  "RG_VALIDATOR_ENDPOINT=http://$validator:8080/2015-03-31/functions/function/invocations" \
  "TESTCONTAINERS_HOST_OVERRIDE=$docker_gateway" \
  > "${KUBECONFIG}.endpoints"
echo 'Kubernetes namespaces, Oracle schemas, and the local image registry are ready.'
