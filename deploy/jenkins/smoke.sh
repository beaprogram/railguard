#!/usr/bin/env bash
set -euo pipefail
ns="railguard-${1:?Provide dev, qa, or prod}"
log=$(mktemp)
kubectl -n "$ns" port-forward service/gateway 18093:8080 > "$log" 2>&1 &
forward=$!
trap 'kill "$forward" 2>/dev/null || true; rm -f "$log"' EXIT
for _ in $(seq 1 30); do
  if curl -fsS http://127.0.0.1:18093/actuator/health/readiness >/dev/null; then
    python3 scripts/smoke-flow.py http://127.0.0.1:18093
    for service in payment-intake limits archive; do
      curl -fsS "http://127.0.0.1:18093/api/system/$service" | jq -e '.status == "UP"'
    done
    exit 0
  fi
  sleep 1
done
cat "$log" >&2
exit 1
