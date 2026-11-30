#!/usr/bin/env bash
# Exercise archive recovery in the fictional local Compose stack.
set -euo pipefail
context=${RAILGUARD_DOCKER_CONTEXT:?Set the isolated RailGuard Docker context}
compose=(docker --context "$context" compose)
id="SMOKE-$(openssl rand -hex 12)"
sql() {
  "${compose[@]}" exec -T oracle sqlplus -s -L / as sysdba
}
count_source() {
  sql <<SQL
WHENEVER SQLERROR EXIT FAILURE
ALTER SESSION SET CONTAINER=FREEPDB1;
SET PAGESIZE 0 HEADING OFF FEEDBACK OFF
SELECT 'SOURCE|' || COUNT(*) FROM railguard.payments WHERE payment_id='$id';
EXIT
SQL
}
run_archive() {
  "${compose[@]}" exec -T archive-service curl -fsS -X POST http://localhost:8080/internal/archive/run
}
sql <<SQL
WHENEVER SQLERROR EXIT FAILURE
ALTER SESSION SET CONTAINER=FREEPDB1;
INSERT INTO railguard.payments VALUES (
  '$id', SYS_EXTRACT_UTC(SYSTIMESTAMP) - INTERVAL '40' DAY, 'DEMO-002', 31.55, 'APPROVED'
);
COMMIT;
EXIT
SQL
trap '"${compose[@]}" start archive-validator >/dev/null' EXIT
"${compose[@]}" stop archive-validator >/dev/null
failure=$(run_archive)
printf '%s\n' "$failure" | jq -e '.status == "FAILED"'
count_source | grep -x 'SOURCE|1'
"${compose[@]}" start archive-validator >/dev/null
for _ in $(seq 1 15); do
  result=$(run_archive)
  if printf '%s\n' "$result" | jq -e '.status == "COMPLETED" and (.result | contains("Archived and validated"))' >/dev/null; then
    printf '%s\n' "$result"
    count_source | grep -x 'SOURCE|0'
    trap - EXIT
    exit 0
  fi
  sleep 1
done
echo 'Archive did not resume after the validator became available' >&2
exit 1
