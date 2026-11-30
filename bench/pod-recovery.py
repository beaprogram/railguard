#!/usr/bin/env python3
"""Delete the local intake pod during API traffic and verify the effects in Oracle."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import importlib.util
from pathlib import Path
import re
import subprocess
import threading
import time
import urllib.error
import uuid

smoke = importlib.util.spec_from_file_location("smoke_flow", Path(__file__).resolve().parents[1] / "scripts/smoke-flow.py")
module = importlib.util.module_from_spec(smoke)
smoke.loader.exec_module(module)
Desk = module.Desk
WORKERS = 12
PAYMENTS = 96


def kubectl(namespace, *args):
    return subprocess.check_output(["kubectl", "-n", namespace, *args], text=True).strip()


def verify_database(context, namespace, prefix):
    schema = namespace.replace("-", "_")
    sql = f"""
WHENEVER SQLERROR EXIT FAILURE
ALTER SESSION SET CONTAINER=FREEPDB1;
SET PAGESIZE 0 FEEDBACK OFF HEADING OFF
SELECT 'ORACLE|' || COUNT(*) || '|' || COUNT(DISTINCT payment_id) || '|' ||
       COUNT(CASE WHEN state='APPROVED' THEN 1 END)
  FROM {schema}.payment_requests WHERE idempotency_key LIKE '{prefix}%';
SELECT 'LEDGER|' || COUNT(*) || '|' || COUNT(DISTINCT p.payment_id)
  FROM {schema}.payments p JOIN {schema}.payment_requests r ON r.payment_id=p.payment_id
  WHERE r.idempotency_key LIKE '{prefix}%';
EXIT
"""
    raw = subprocess.check_output(
        ["docker", "--context", context, "exec", "-i", "railguard-oracle-1", "sqlplus", "-L", "-s", "/", "as", "sysdba"],
        text=True, input=sql,
    )
    requests, distinct, approved = map(int, re.search(r"ORACLE\|(\d+)\|(\d+)\|(\d+)", raw).groups())
    ledger, unique_ledger = map(int, re.search(r"LEDGER\|(\d+)\|(\d+)", raw).groups())
    print(f"ORACLE|requests={requests}|distinct_ids={distinct}|approved={approved}|ledger_rows={ledger}|duplicate_rows={ledger - unique_ledger}")
    assert (requests, distinct, approved, ledger, unique_ledger) == (PAYMENTS,) * 5


def run(url, namespace, context):
    prefix = f"RG-{uuid.uuid4().hex[:10]}-"
    original = kubectl(namespace, "get", "pod", "-l", "app.kubernetes.io/name=payment-intake", "-o", "jsonpath={.items[0].metadata.uid}:{.items[0].metadata.name}")
    old_uid, old_pod = original.split(":")
    start = threading.Barrier(WORKERS)
    reached_load = threading.Event()
    pod_deletion = threading.Event()
    attempt_lock = threading.Lock()
    attempts = 0
    recovered = Counter()

    def post(desk, key, body):
        nonlocal attempts
        for _ in range(100):
            try:
                if desk is None:
                    desk = Desk(url, "alex")
                with attempt_lock:
                    attempts += 1
                    if attempts == WORKERS:
                        reached_load.set()
                status, payment = desk.post("/api/payments", body, key=key)
                if status == 200 and payment["state"] == "APPROVED":
                    return desk, payment["paymentId"]
                gateway_disconnect = (
                    status == 500 and pod_deletion.is_set() and payment and "requestId" in payment
                )
                pending = status == 200 and payment and payment.get("state") == "PENDING"
                if status not in (401, 403, 502, 503, 504) and not gateway_disconnect and not pending:
                    raise RuntimeError(f"Unexpected payment response: HTTP {status} {payment}")
                label = str(status)
            except (urllib.error.URLError, TimeoutError, ConnectionError, AssertionError) as failure:
                label = type(failure).__name__
            with attempt_lock:
                recovered[label] += 1
            desk = None
            time.sleep(0.4)
        raise RuntimeError(f"Retry time exhausted for {key}")

    def worker(first):
        desk = Desk(url, "alex")
        start.wait(timeout=25)
        body = {"customerId": "DEMO-002", "amount": "1.00"}
        ids = []
        for number in range(first, PAYMENTS, WORKERS):
            key = f"{prefix}{number:03d}"
            desk, original_id = post(desk, key, body)
            desk, replay_id = post(desk, key, body)
            assert original_id == replay_id, (key, original_id, replay_id)
            ids.append(original_id)
        return ids

    def disrupt():
        if not reached_load.wait(30):
            raise RuntimeError("Intake load did not start")
        pod_deletion.set()
        print(f"POD_DELETE|{old_pod}|{old_uid}", flush=True)
        print(kubectl(namespace, "delete", "pod", old_pod, "--grace-period=0", "--force", "--wait=false"), flush=True)

    started = time.monotonic()
    with ThreadPoolExecutor(max_workers=WORKERS + 1) as pool:
        disruption = pool.submit(disrupt)
        ids = [payment_id for batch in pool.map(worker, range(WORKERS)) for payment_id in batch]
        disruption.result()
    kubectl(namespace, "rollout", "status", "deployment/payment-intake", "--timeout=120s")
    replacement = kubectl(namespace, "get", "pod", "-l", "app.kubernetes.io/name=payment-intake", "-o", "jsonpath={.items[0].metadata.uid}")
    assert replacement and replacement != old_uid
    assert len(set(ids)) == PAYMENTS
    assert recovered, "The pod deletion did not overlap an active client retry"
    print(f"POD_READY|{replacement}")
    print(f"API|unique_payments={len(set(ids))}|matched_replays={len(ids)}|workers={WORKERS}|attempts={attempts}|recoverable_errors={dict(recovered)}|seconds={time.monotonic() - started:.2f}")
    verify_database(context, namespace, prefix)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url")
    parser.add_argument("--namespace", choices=("railguard-dev", "railguard-qa", "railguard-prod"), default="railguard-dev")
    parser.add_argument("--docker-context", required=True)
    options = parser.parse_args()
    run(options.url, options.namespace, options.docker_context)
