# RailGuard

**Payment limits and exception review for a fictional Canadian bank.**

[![Verify](https://github.com/beaprogram/railguard/actions/workflows/verify.yml/badge.svg)](https://github.com/beaprogram/railguard/actions/workflows/verify.yml)

A payment arrives twice after a timeout. Two payments compete for the last dollars of a daily limit. A reviewer needs to see why one was held and who decided its outcome. RailGuard makes those cases reproducible on one machine. It was inspired by Canada's [Real-Time Rail launch](https://www.payments.ca/new-source-strength-canadas-economy-canadas-real-time-rail-now-live) and uses fictional customers and CAD payments throughout.

## Run the demo

With Docker and Compose running, enter this repository and run:

```bash
docker compose up --build --wait
```

Open [the operations desk](http://127.0.0.1:8093). The first start downloads the Oracle image and may take a few minutes.

| Demo identity | What to try |
| --- | --- |
| Alex · analyst | Submit CAD 250 for Alder Components and open the resulting exception. Retry with the same idempotency key to see the original payment ID. |
| Morgan · reviewer | In a separate browser session, open the exception, reject it with a note, then select the **Rejected** filter and open the case to see the audit history. Rejection releases any reservation for that payment. |
| Casey · administrator | Review exceptions with the administrator role and inspect service readiness through **Service status**. |

The fictional password for all three local accounts is `RailGuardDemo!21`. The gateway listens on loopback. Older payments are eligible for the Spring Batch job at 01:00 UTC. The [archive recovery smoke test](scripts/smoke-archive.sh) creates its own synthetic row so it can run immediately.

## Architecture

```mermaid
flowchart LR
  UI[Angular operations desk] --> GW[Spring Cloud Gateway]
  GW --> Intake[Payment intake and review API]
  Intake --> Limits[Limits service]
  Limits -->|SimpleJdbcCall| PLSQL[LIMITS_PKG]
  Intake -->|JPA, JDBC and Flyway| Oracle[(Oracle Database Free)]
  PLSQL --> Oracle
  Oracle -->|Stage terminal payment rows| Batch[Spring Batch archive]
  Batch -->|CSV and manifest| S3[(S3-compatible object store)]
  S3 --> Validator[AWS Lambda validator]
  Validator -->|Checksum and row-count receipt| S3
  S3 -->|Verified receipt| Batch
  Batch -->|Delete validated rows| Oracle
```

- **Intake.** A unique Oracle key binds each request to the hash of its original payload. Matching retries return the same payment ID, even after the history record has been archived. A different payload under the same key returns HTTP 409. A scheduled worker retries requests left pending after a service interruption.
- **Limits.** `LIMITS_PKG.CHECK_AND_RESERVE` locks a customer's limit row and checks daily and per-payment limits before reserving. A reservation keyed by payment ID makes the operation replay-safe. The lock works like a single teller window for each customer, so the next request reads the balance left by the previous one.
- **Review.** Spring Security uses an HttpOnly session cookie and CSRF tokens. Reviewer and administrator decisions require a note and the current version. The case, reservation release where applicable, and audit entry update in the same transaction. Hard limits still apply at approval.
- **Archive.** Spring Batch writes deterministic CSV batches and SHA-256 manifests. Lambda validates the schema, row count and checksum. Oracle history is removed after a matching receipt. If validation is delayed, the staged batch remains available for retry. The separate SQL benchmark exercises partition exchange because Oracle DDL commits independently of the receipt transaction.
- **Health.** All four services expose Actuator readiness and Prometheus-format metrics. Only the gateway is exposed on the host in Compose. The gateway forwards selected readiness endpoints; internal limits and archive job endpoints stay on the service network.

## Measured results

| Experiment | Verified local result |
| --- | --- |
| Archive staging, 500,000 Oracle rows | 36,232 rows/s with the row loop and 47,304 rows/s with bulk operations, using median elapsed time across three runs per method |
| Exception queue, 500,000 seeded cases | 26.8 ms baseline → 16.0 ms with index → 9.0 ms with index and partition pruning |
| Oracle partition exchange | 175,000 rows moved to a staging table in 40 ms |
| Concurrent payment limits | 64 attempts at up to eight concurrent transactions. Oracle accepted 10, limited 54, and committed CAD 1,000 against a CAD 1,000 cap with zero violations. |
| Intake pod termination | 96 payments and 96 matching replays from 12 workers, zero duplicate ledger rows |
| Jenkins release on kind | Same image across dev, QA and prod, 5 min 48 s from commit through prod smoke check |

See [the benchmark record](bench/RESULTS.md) for reproduction commands, the raw Oracle execution plans, the pod failure experiment, and Jenkins timings.

## Release and testing

[Jenkins on kind](deploy/jenkins/README.md) builds the image once and promotes its registry digest through the `railguard-dev`, `railguard-qa` and `railguard-prod` namespaces. It runs automated checks in dev and QA, pauses for an operator to approve the local prod deployment, and then verifies prod against the same live smoke script. The approval is like signing a release checklist after seeing QA pass.

| uDeploy concept | RailGuard equivalent |
| --- | --- |
| Component version | Immutable Docker image digest tagged with the Git revision |
| Application process | Jenkins stage that installs the same Helm chart |
| Environment and inventory | The kind namespace, its Oracle credentials, Helm values, and deployed digest |
| Environment gate | Jenkins `input` step before the local prod namespace |

The [GitHub Actions workflow](.github/workflows/verify.yml) runs Java and Angular tests, including Oracle Testcontainers and Playwright against Compose. [Helm and EKS](deploy/helm/README.md) explains the optional deployment template. [Terraform](infra/aws/main.tf) defines S3 and Lambda infrastructure. The default local workflow requires no cloud account.

## Role requirements demonstrated

| Requirement | Where to look |
| --- | --- |
| Java 21, Spring Boot, JPA, and REST | [Payment intake](payment-intake/) and [gateway routes](gateway/src/main/resources/application.yml) |
| Oracle, SQL, PL/SQL, and tuning | [Flyway packages and indexes](db/) and [benchmark scripts](bench/) |
| Angular, RxJS and reactive forms | [Desk, queue, and login](frontend/src/) |
| Microservices and troubleshooting | [Compose topology](docker-compose.yml) and [pod recovery test](bench/pod-recovery.py) |
| Spring Batch, S3 and Lambda | [Archive worker](archive-service/), [validator](lambda/archive-validator/) and [AWS infrastructure](infra/aws/) |
| Kubernetes, Helm, Jenkins, and promotion | [Chart](deploy/helm/), [Jenkinsfile](Jenkinsfile) and [operator guide](deploy/jenkins/README.md) |

## AI-assisted development

Codex helped implement the services and UI, draft tests and runbooks, and diagnose problems found during real runs. For example, the Oracle integration run caught a Testcontainers image-reference issue, and the browser tests caught an assumption about reading a completed response. The published benchmark numbers come from the linked command output, Oracle plans and Jenkins logs. Review the package, test and evidence together before using a metric in an interview.

## Demo boundaries

The repository implements an internal limit and review workflow on fictional data. Session state lives in the intake pod, so an intake restart can require sign-in while durable payment keys and reservations survive. The EKS and Terraform files are optional templates. Keep the demo network private and use identity provisioning and TLS before adapting the system to a hosted environment.
