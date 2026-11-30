# RailGuard benchmark results

All measurements use synthetic data and a local Apple M4 Mac with a Colima Docker VM. Oracle was Database Free `23.26.4-slim` (ARM64). The SQL experiment ran in a disposable Oracle schema on November 29, 2026, Atlantic time, with 2 vCPUs and 4 GiB assigned to the VM. The later concurrency, Kubernetes and Jenkins runs used 4 vCPUs and 7 GiB. Times describe this setup and dataset.

## Oracle archive and queue

With the Compose Oracle instance running, run `RAILGUARD_DOCKER_CONTEXT=<context> bench/run-oracle.sh` at the repository root. The script creates a benchmark schema, applies the ledger and PL/SQL migrations, runs [the SQL](oracle.sql), and drops that schema. See the [raw results and plans](evidence/oracle-local.txt).

| Method | Run 1 | Run 2 | Run 3 | Median throughput |
| --- | ---: | ---: | ---: | ---: |
| Row loop | 13.80 s | 18.68 s | 13.59 s | 36,232 rows/s |
| BULK COLLECT / FORALL | 12.62 s | 10.57 s | 8.24 s | 47,304 rows/s |

The fixture derives 500,000 payments from Oracle `LEVEL` and puts them across 80 dates starting January 1, 2025. Both methods stage 500,000 rows and the benchmark checks their amount totals. Each trial rolls back its staged rows. The benchmark alternates which method goes first and uses server-side `DBMS_UTILITY.GET_TIME`. Bulk staging throughput was **30.6% higher** at the median. Upload, Lambda validation and source deletion are outside the timed staging operation.

For partition exchange, the benchmark verified **175,000** February 2025 rows moved to the exchange table in **40 ms** and the original partition was empty afterward. The measurement covers the metadata exchange on local Oracle.

| Queue query | Average of 50 measured calls | Oracle plan |
| --- | ---: | --- |
| No queue index, date wrapped in `TRUNC` | 26.8 ms | Full scan across date partitions |
| Composite local index, same date expression | 16.0 ms | Local index range scan across date partitions |
| Same index, direct date predicate | 9.0 ms | Partition range iterator with local index range scan |

The queue fixture adds 500,000 cases over 365 days, with approximately one in eleven open. The cutoff is October 3, 2026. Each run performed one untimed warmup and then materialized the same ordered 100 IDs across 50 server-side calls. The direct date predicate and composite index reduced mean query latency by **66.4%** on that fixture.

## Concurrent reservations

Run `mvn -B -ntp -P oracle-it -pl limits-service -am verify` with Docker reachable. Both tests passed on November 30, 2026. The [test](../limits-service/src/test/java/dev/railguard/limitsservice/LimitsOracleIT.java) fired 64 CAD 100 requests at one CAD 1,000 limit using eight workers. Oracle accepted 10, returned the daily-limit error for 54, and recorded CAD 1,000 in usage with **zero cap violations**. A second test checked rollback, replay, changed amount, individual cap and reservation release. [Evidence](evidence/oracle-concurrency.txt).

## Archive recovery

Run `RAILGUARD_DOCKER_CONTEXT=<context> scripts/smoke-archive.sh` against the running default Compose stack. The command inserts one old fixture payment, stops the local validator, checks the job failed while the row remained, then restarts validation and checks that Oracle removed the row. [Evidence](evidence/archive-recovery.txt).

## Kubernetes pod recovery

On November 30, 2026, 12 workers submitted 96 synthetic payments through the dev gateway and replayed every key. The benchmark forcibly deleted the original payment-intake pod after the first submission attempts started, retried with the same request keys, and checked that Kubernetes created a pod with a different UID. The combined run took **17.77 seconds**. Oracle recorded **96 approved requests, 96 distinct IDs, 96 ledger rows and zero duplicate rows**.

With the kind demo deployed, port-forward the `railguard-dev` gateway to local port 18095. From the repository root run `python3 bench/pod-recovery.py http://127.0.0.1:18095 --docker-context <context>`. Use only the fictional local dev namespace. [Pod and Oracle evidence](evidence/pod-recovery.txt).

## Jenkins promotion

Jenkins LTS 2.580.3 run 4 promoted source revision `2f21e0a6a8e75941cee46bfe8315484e2d23a13f` on November 30, 2026. The application ran on Kubernetes v1.35.8 with kind v0.33.0 and Helm 4.3.2. The namespaces used separate schemas on the same local Oracle instance.

- **Commit to local prod:** 5 min 48 s, measured from the Git committer timestamp to the completion of the prod smoke test.
- **Jenkins run:** 5 min 41.233 s, reported by Jenkins. The run includes the operator approval and time for prod services to become healthy while sharing the VM.
- **Artifact:** one matching image digest across all twelve deployments. The pipeline stopped for input after two passing smoke checks. The prod smoke check ran after approval.

| Stage | Checks passed |
| --- | --- |
| Checkout / Build | Source revision recorded, Java and Angular compiled, Helm linted |
| Unit Tests | Five Java tests and two Angular component tests |
| Integration Tests | Two real Oracle Testcontainers tests |
| Build Images | Five Java tests repeated during image packaging |
| Smoke Test Dev | One live workflow and three service readiness checks |
| Smoke Test QA | One live workflow and three service readiness checks |
| Manual Approval | One operator approval |
| Deploy Prod | One live workflow and three service readiness checks |

[Selected Jenkins console output, run timing and images in each namespace](evidence/jenkins-promotion.txt). [Archive verification in local prod](evidence/kind-archive.txt). The two Playwright workflows ran separately against Compose.
