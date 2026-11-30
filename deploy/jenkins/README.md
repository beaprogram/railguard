# Jenkins release demo on kind

The pipeline is designed for a dedicated local Docker daemon. It uses Docker socket access to build images and create temporary Oracle test containers. Use a separate daemon for this demo so Jenkins does not control other workloads. Jenkins is bound to localhost. Nothing in this guide requires an AWS account.

## Prerequisites

- Docker Engine and Compose
- kind 0.33.0, Helm 4.3.2, kubectl 1.35.0, Git, OpenSSL, jq and Python 3 on the host
- At least 7 GiB RAM and roughly 35 GiB for the Docker VM if you run Compose, Oracle Testcontainers, and kind at once
- A committed checkout with a private bootstrap password exported as `RAILGUARD_JENKINS_PASSWORD`

From the repository root, set `DOCKER_CONTEXT` to the isolated Docker daemon and `KUBECONFIG` to a dedicated path. Run:

```bash
docker compose up -d --build --wait oracle s3 archive-validator
deploy/jenkins/setup-kind.sh
deploy/jenkins/start.sh
```

Sign in to [local Jenkins](http://127.0.0.1:8084) as `demo-operator` and click **Build Now** on **railguard**. Review the dev and QA smoke stages. Jenkins pauses at **Manual Approval** until you click **Proceed**. Prod is a namespace in your local cluster.

The bootstrap binds a Git bundle for one immutable local revision. To test a newer commit with the bootstrap, remove the local `railguard-jenkins` container first, then rerun the start script from the updated checkout. A regular Jenkins project configured from SCM can use the repository's `Jenkinsfile` with the same local registry, namespaces and endpoints.

Optional archive emulation with LocalStack:

```bash
RAILGUARD_S3_ENDPOINT=http://localstack:4566 docker compose --profile localstack up --build --wait
```

This development option uses LocalStack for S3 while the AWS Lambda runtime emulator runs the validation handler. The default Compose path uses RustFS and the same Lambda runtime emulator. Both are private to the Docker network.
