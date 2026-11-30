# Archive validator

`handler.py` accepts an S3 event for an archive manifest. It verifies the bucket and key, bounds the data it reads, checks the expected CSV header and row count, and compares the SHA-256 checksum. It writes a JSON receipt to `receipts/<batch-id>.json`. The archive service checks all receipt fields before removing an Oracle payment.

Compose uses the official AWS Python Lambda runtime emulator and RustFS for the default local path. Compose also has an optional LocalStack S3 profile. The hosted template wires private S3 notifications to this same handler in [Terraform](../../infra/aws/main.tf).
