#!/usr/bin/env bash
set -euo pipefail
stage=${1:?Use dev, qa, or prod}
case "$stage" in dev|qa|prod) ;; *) exit 2 ;; esac
namespace="railguard-$stage"
: "${RG_IMAGE_DIGEST:?Set the digest from the Build Images stage}"
: "${RG_S3_ENDPOINT:?Set the local object store endpoint}"
: "${RG_VALIDATOR_ENDPOINT:?Set the local Lambda runtime endpoint}"
helm upgrade --install railguard deploy/helm \
  --namespace "$namespace" \
  --values "deploy/helm/values-$stage.yaml" \
  --set "image.repository=${RG_IMAGE_REPOSITORY:-localhost:5051/railguard/app}" \
  --set "image.digest=$RG_IMAGE_DIGEST" \
  --set-string "archive.endpoint=$RG_S3_ENDPOINT" \
  --set-string "archive.validator=$RG_VALIDATOR_ENDPOINT" \
  --wait --timeout 6m
kubectl -n "$namespace" get deployments \
  -o custom-columns='SERVICE:.metadata.name,READY:.status.readyReplicas,IMAGE:.spec.template.spec.containers[0].image'
