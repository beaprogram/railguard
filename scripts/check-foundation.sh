#!/bin/sh
set -eu

root=${RAILGUARD_URL:-http://127.0.0.1:8093}

for path in /actuator/health/readiness /api/system/payment-intake /api/system/limits /api/system/archive; do
    result=$(curl --fail --silent --show-error --max-time 10 "$root$path")
    if ! printf '%s' "$result" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'; then
        printf '%s returned an unexpected response: %s\n' "$path" "$result" >&2
        exit 1
    fi
    printf '%s is UP\n' "$path"
done

if ! curl --fail --silent --show-error --max-time 10 "$root/" | grep -q '<railguard-root>'; then
    printf 'Angular entry point is unavailable\n' >&2
    exit 1
fi
printf 'Angular entry point is available\n'
