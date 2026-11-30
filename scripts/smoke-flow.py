#!/usr/bin/env python3
"""Verify sessions, authorization, idempotency, review and audit against a live stack."""
import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid


class Desk:
    def __init__(self, root, identity):
        self.root = root.rstrip("/")
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        status, _ = self.post("/api/login", {
            "username": identity, "password": "RailGuardDemo!21"
        }, form=True)
        assert status == 204, (identity, status)

    def request(self, path, data=None, headers=None):
        request = urllib.request.Request(self.root + path, data=data, headers=headers or {})
        try:
            with self.http.open(request, timeout=20) as response:
                raw = response.read()
                return response.status, json.loads(raw) if raw else None
        except urllib.error.HTTPError as error:
            raw = error.read()
            is_json = error.headers.get_content_type().endswith("json")
            return error.code, json.loads(raw) if raw and is_json else None

    def get(self, path):
        status, data = self.request(path)
        assert status == 200 and data is not None, (status, data)
        return data

    def post(self, path, body, key=None, form=False):
        csrf = self.get("/api/csrf")
        headers = {csrf["header"]: csrf["token"]}
        if key:
            headers["Idempotency-Key"] = key
        if form:
            data = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        return self.request(path, data, headers)


def run(root):
    analyst = Desk(root, "alex")
    reviewer = Desk(root, "morgan")
    key = str(uuid.uuid4())
    body = {"customerId": "DEMO-001", "amount": "250.00"}
    status, payment = analyst.post("/api/payments", body, key=key)
    assert status == 200 and payment["state"] == "REVIEW", (status, payment)
    assert analyst.post("/api/payments", body, key=key)[1]["paymentId"] == payment["paymentId"]
    assert analyst.post("/api/payments", {**body, "amount": "251.00"}, key=key)[0] == 409
    path = f'/api/exceptions/{payment["paymentId"]}/decision'
    review = {"version": payment["version"], "decision": "REJECT", "note": "Smoke test releases the reserved amount"}
    assert analyst.post(path, review)[0] == 403
    status, result = reviewer.post(path, review)
    assert status == 200 and result["state"] == "REJECTED", (status, result)
    assert reviewer.post(path, review)[0] == 409
    audit = reviewer.get(f'/api/payments/{payment["paymentId"]}/audit')
    assert [row["action"] for row in audit] == ["RECEIVED", "QUEUED_FOR_REVIEW", "REVIEW_REJECTED"], audit
    print("Verified login, CSRF, idempotent payments, role restrictions, stale review and audit.")


if __name__ == "__main__":
    run(sys.argv[1] if len(sys.argv) > 1 else os.getenv("RAILGUARD_URL", "http://127.0.0.1:8093"))
