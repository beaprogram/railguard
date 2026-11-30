terraform {
  required_version = ">= 1.10.0, < 2.0.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "6.74.0"
    }
    archive = {
      source  = "hashicorp/archive"
      version = "2.8.1"
    }
  }
}

provider "aws" {
  region = var.region
}

variable "region" {
  type    = string
  default = "ca-central-1"
}

variable "bucket_name" {
  type        = string
  description = "An AWS-globally unique name for this dedicated archive bucket."
}

resource "aws_s3_bucket" "archives" {
  bucket = var.bucket_name
}

resource "aws_s3_bucket_public_access_block" "archives" {
  bucket                  = aws_s3_bucket.archives.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "archives" {
  bucket = aws_s3_bucket.archives.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_policy" "tls_only" {
  bucket = aws_s3_bucket.archives.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "RequireTLS"
      Effect    = "Deny"
      Principal = "*"
      Action    = "s3:*"
      Resource  = [aws_s3_bucket.archives.arn, "${aws_s3_bucket.archives.arn}/*"]
      Condition = { Bool = { "aws:SecureTransport" = "false" } }
    }]
  })
}

resource "aws_iam_role" "validator" {
  name_prefix = "railguard-validator-"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "lambda.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_cloudwatch_log_group" "validator" {
  name              = "/aws/lambda/${aws_iam_role.validator.name}"
  retention_in_days = 7
}

resource "aws_iam_role_policy" "validator" {
  role = aws_iam_role.validator.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      { Effect = "Allow", Action = "s3:GetObject", Resource = "${aws_s3_bucket.archives.arn}/archives/*" },
      { Effect = "Allow", Action = "s3:PutObject", Resource = "${aws_s3_bucket.archives.arn}/receipts/*" },
      { Effect = "Allow", Action = ["logs:CreateLogStream", "logs:PutLogEvents"], Resource = "${aws_cloudwatch_log_group.validator.arn}:*" }
    ]
  })
}

data "archive_file" "validator" {
  type        = "zip"
  source_file = "${path.module}/../../lambda/archive-validator/handler.py"
  output_path = "${path.module}/validator.zip"
}

resource "aws_lambda_function" "validator" {
  function_name    = aws_iam_role.validator.name
  filename         = data.archive_file.validator.output_path
  source_code_hash = data.archive_file.validator.output_base64sha256
  role             = aws_iam_role.validator.arn
  handler          = "handler.handler"
  runtime          = "python3.13"
  architectures    = ["arm64"]
  memory_size      = 128
  timeout          = 30

  environment {
    variables = { ARCHIVE_BUCKET = aws_s3_bucket.archives.id }
  }

  depends_on = [aws_iam_role_policy.validator]
}

resource "aws_lambda_permission" "s3" {
  statement_id   = "AllowDedicatedArchiveBucket"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.validator.function_name
  principal      = "s3.amazonaws.com"
  source_arn     = aws_s3_bucket.archives.arn
  source_account = data.aws_caller_identity.current.account_id
}

data "aws_caller_identity" "current" {}

resource "aws_s3_bucket_notification" "validate" {
  bucket = aws_s3_bucket.archives.id
  lambda_function {
    lambda_function_arn = aws_lambda_function.validator.arn
    events              = ["s3:ObjectCreated:*"]
    filter_prefix       = "archives/"
    filter_suffix       = ".manifest.json"
  }
  depends_on = [aws_lambda_permission.s3]
}

resource "aws_iam_policy" "archive_writer" {
  name_prefix = "railguard-archive-writer-"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      { Effect = "Allow", Action = "s3:ListBucket", Resource = aws_s3_bucket.archives.arn },
      { Effect = "Allow", Action = "s3:PutObject", Resource = "${aws_s3_bucket.archives.arn}/archives/*" },
      { Effect = "Allow", Action = "s3:GetObject", Resource = "${aws_s3_bucket.archives.arn}/receipts/*" }
    ]
  })
}

output "archive_bucket" {
  value = aws_s3_bucket.archives.id
}

output "archive_writer_policy_arn" {
  value = aws_iam_policy.archive_writer.arn
}
