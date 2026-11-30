#!/bin/sh
# Run only on the RailGuard development Oracle container.
set -eu
cd "$(dirname "$0")/.."

context=${RAILGUARD_DOCKER_CONTEXT:-colima-rg-dev}
schema="RG_BENCH_$(date '+%s')"
run_sql() {
    docker --context "$context" compose exec -T oracle sqlplus -s -L "$@"
}

cleanup() {
    run_sql / as sysdba >/dev/null 2>&1 <<SQL || true
ALTER SESSION SET CONTAINER=FREEPDB1;
DROP USER $schema CASCADE;
EXIT
SQL
}
trap cleanup EXIT

run_sql / as sysdba <<SQL
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER SESSION SET CONTAINER=FREEPDB1;
CREATE USER $schema IDENTIFIED BY RailguardBenchOnly21 QUOTA UNLIMITED ON USERS;
GRANT CREATE SESSION, CREATE TABLE, CREATE PROCEDURE, CREATE SEQUENCE TO $schema;
EXIT
SQL

{
    printf '%s\n' 'WHENEVER SQLERROR EXIT SQL.SQLCODE' 'SET ECHO OFF' 'SET SQLBLANKLINES ON'
    for migration in db/src/main/resources/db/migration/V[123]__*.sql; do
        cat "$migration"
        printf '\n'
    done
    cat <<'SQL'
DECLARE
    v_errors NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_errors FROM user_errors;
    IF v_errors>0 THEN raise_application_error(-20205,'Migration compilation errors'); END IF;
END;
/
SQL
    cat bench/oracle.sql
    printf '\nEXIT\n'
} | run_sql "$schema/RailguardBenchOnly21@localhost:1521/FREEPDB1"
