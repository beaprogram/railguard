import csv
import hashlib
import io
import json
import os
import re
from urllib.parse import unquote_plus

import boto3

HEADER = ["payment_id", "created_at_utc", "customer_id", "amount", "state"]
MANIFEST = re.compile(r"archives/([0-9a-f-]{36})\.manifest\.json\Z")


def validate_csv(payload, rows, digest):
    if hashlib.sha256(payload).hexdigest() != digest:
        return False
    rdr = csv.reader(io.StringIO(payload.decode("utf-8"), newline=""), strict=True)
    if next(rdr, None) != HEADER:
        return False
    count = 0
    for row in rdr:
        if len(row) != len(HEADER):
            return False
        count += 1
    return count == rows


def events(event):
    if "Records" not in event:
        yield event["bucket"], event["manifestKey"]
        return
    for record in event["Records"]:
        yield record["s3"]["bucket"]["name"], unquote_plus(record["s3"]["object"]["key"])


def handler(event, _context):
    s3 = boto3.client("s3", endpoint_url=os.getenv("S3_ENDPOINT"),
                      config=boto3.session.Config(s3={"addressing_style": "path"}))
    approved_buckets = set(os.getenv("ARCHIVE_BUCKETS", os.environ["ARCHIVE_BUCKET"]).split(","))
    results = []
    for bucket, key in events(event):
        match = MANIFEST.fullmatch(key)
        if bucket not in approved_buckets or not match:
            raise ValueError("Unexpected manifest event")
        batch = match.group(1)
        archive_key = f"archives/{batch}.csv"
        manifest = json.loads(s3.get_object(Bucket=bucket, Key=key)["Body"].read(4096))
        if (manifest.get("key") != archive_key or manifest.get("batchId") != batch
                or not isinstance(manifest.get("rows"), int) or not 0 < manifest["rows"] <= 2000
                or not re.fullmatch(r"[a-f0-9]{64}", str(manifest.get("sha256")))):
            raise ValueError("Invalid archive manifest")
        payload = s3.get_object(Bucket=bucket, Key=archive_key)["Body"].read(2_000_001)
        try:
            ok = len(payload) <= 2_000_000 and validate_csv(payload, manifest["rows"], manifest["sha256"])
        except (UnicodeDecodeError, csv.Error):
            ok = False
        receipt = {**manifest, "status": "VALID" if ok else "INVALID"}
        s3.put_object(Bucket=bucket, Key=f"receipts/{batch}.json",
                      Body=json.dumps(receipt).encode(), ContentType="application/json")
        results.append(receipt)
    return {"receipts": results}
