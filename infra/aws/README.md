# Optional AWS archive infrastructure

This Terraform module defines a dedicated encrypted and private S3 bucket, a Python 3.13 Lambda that validates manifests, and least-privilege policies for the Lambda and archive writer. The S3 notification fires for new `archives/*.manifest.json` objects. Each successful or invalid receipt is written below `receipts/`.

Validate locally from this directory with `terraform init -backend=false`, followed by `terraform validate`. Validation and Helm rendering were completed locally. Apply the template only on an AWS account you control after evaluating the charges. The [default local demo](../../README.md) uses Docker and emulates the object store and Lambda runtime.
