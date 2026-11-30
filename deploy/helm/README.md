# RailGuard Helm chart

The chart renders four Deployments and ClusterIP Services, with readiness and liveness probes. The application image is supplied as a registry repository and a required SHA-256 digest. Dev, QA and prod use separate namespaces and Oracle schemas in [the local Jenkins demo](../jenkins/README.md).

## Optional AWS EKS configuration

The example values file was rendered locally. For a private EKS deployment, provide an ECR image repository and digest, a database secret, and a private archive bucket. The `railguard-db` secret contains `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`. Give the archive service account an AWS role using EKS Pod Identity, or annotate it for IRSA with `serviceAccount.annotations` and an existing role. The AWS SDK uses its standard credential chain when the S3 emulator endpoint is absent.

From the repository root, once these cloud prerequisites exist:

```bash
helm upgrade --install railguard deploy/helm --namespace railguard --create-namespace \
  -f deploy/helm/values-eks.yaml --set-string image.repository="$RAILGUARD_ECR_REPO" \
  --set-string image.digest="$RAILGUARD_IMAGE_DIGEST" \
  --set-string archive.bucket="$RAILGUARD_ARCHIVE_BUCKET" --wait
```

`infra/aws` supplies the bucket, encryption, Lambda and the archive-writer policy. The demo uses fictional users and ephemeral HTTP sessions. Any actual hosted deployment requires its own network and identity design. EKS and associated AWS services can incur charges.
