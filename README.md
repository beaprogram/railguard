# RailGuard

RailGuard is a portfolio simulation of a fictional bank's always-open payment limits and exception desk. Its workflow is inspired by [Canada's Real-Time Rail](https://www.payments.ca/canadas-real-time-rail-quarterly-update-jude-pinto-2026-q4). All records and identities are fictional.

## Checkpoint 1

The gateway and three Java services start as separate containers. The Angular status page calls the gateway on the same origin. The payment intake, limits, and archive readiness endpoints each check a live Oracle connection. Actuator and Prometheus metrics are available on each service within the Compose network.

During the foundation checkpoint the four processes use one local image containing four executable Java modules. This lets Compose build the Maven reactor once without requiring Docker Buildx. The gateway is the only service published to the host and binds to loopback. It exposes downstream status routes only. Payment intake, authorization, and archiving behavior enter in later checkpoints.

```mermaid
flowchart LR
    B[Angular status page] --> G[Spring Cloud Gateway]
    G --> P[Payment intake]
    G --> L[Limits service]
    G --> A[Archive service]
    P --> O[(Oracle Free)]
    L --> O
    A --> O
```

## Run locally

With an active Docker engine and Docker Compose v2 or newer, run from the RailGuard project root:

```sh
docker compose up --build --wait
```

Open [the status page](http://127.0.0.1:8093) and look for four Ready states. The initial Oracle startup and dependency downloads can take a few minutes. Set `RAILGUARD_PORT` to override port 8093. The Compose Oracle password is a local demo value. Services read the same bootstrap account for readiness at this checkpoint. The Oracle data volume persists between restarts.

On Arup's Mac, `colima-rg-dev` is a separate Docker context. Its VM lives on the SSD under `/Volumes/PortableSSD/Projects/.colima-railguard`. If its VM is stopped, restart it with:

```sh
env COLIMA_HOME=/Volumes/PortableSSD/Projects/.colima-railguard colima start --profile rg-dev --activate=false
```

From the RailGuard project root, select that Docker context explicitly:

```sh
docker --context colima-rg-dev compose up --build --wait
```

The [foundation verification script](scripts/check-foundation.sh) checks all four readiness endpoints and the Angular entry point against `RAILGUARD_URL` or the default local address.

## Pinned versions

| Tool | Version |
| --- | --- |
| Eclipse Temurin Java | 21, digest-pinned build and runtime images. The tested ARM64 runtime reports 21.0.13+9. The x86-64 variant uses a different patch. |
| Maven | 3.9.12 |
| Spring Boot | 3.5.16 |
| Spring Cloud | 2025.0.3 |
| Angular and CLI | 22.3.0 |
| TypeScript | 6.0.3 |
| Node | 24.22.1 |
| Oracle Database Free | `23.26.4-slim`, digest-pinned |
| Helm | 4.3.2, scheduled for Checkpoint 8 |
| kind | 0.33.0, scheduled for Checkpoint 8 |

Spring Cloud 2025.0.3 is the final open-source release for the Spring Boot 3.5-compatible train. This checkpoint uses it for the local Boot 3.x portfolio requirement. Reassess the framework line before a public deployment. [Spring Cloud release notes](https://spring.io/blog/2026/06/11/spring-cloud-2025-0-3-aka-northfields-has-been-released/)

See [benchmark evidence](bench/RESULTS.md). Checkpoint 1 adds startup verification. Resume measurements begin at the relevant benchmark checkpoints.

## Checkpoint 1 verification

Built from the SSD project on macOS ARM64. Docker Compose waited for Oracle and all four containers to become healthy. The foundation smoke check passed for the gateway, all three Oracle-backed routes, and the Angular entry point. The status page showed four Ready states before and after refresh. Prometheus returned JVM metrics from each service.

The foundation has no payment workload, so the benchmark table remains marked TO BE MEASURED.
