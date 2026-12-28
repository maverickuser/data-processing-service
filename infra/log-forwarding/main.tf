# Sends existing CloudWatch log groups to HyperDX (decision 0044). It owns the forwarder and its
# subscriptions only; the log groups belong to the roots and services that create them.
data "aws_caller_identity" "current" {}

locals {
  name = "bondplatform-log-forwarder"
}

data "archive_file" "function" {
  type        = "zip"
  source_file = "${path.module}/function/forwarder.py"
  output_path = "${path.module}/.build/forwarder.zip"
}

# Never subscribed: forwarding the forwarder's own logs would loop.
resource "aws_cloudwatch_log_group" "forwarder" {
  name              = "/aws/lambda/${local.name}"
  retention_in_days = 30
}

resource "aws_iam_role" "forwarder" {
  name = local.name
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRole"
      Principal = { Service = "lambda.amazonaws.com" }
    }]
  })
}

resource "aws_iam_role_policy" "forwarder" {
  name = local.name
  role = aws_iam_role.forwarder.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
      Resource = ["${aws_cloudwatch_log_group.forwarder.arn}:*", "${aws_cloudwatch_log_group.forwarder_us_east_1.arn}:*"]
      }, {
      Effect   = "Allow"
      Action   = "ssm:GetParameter"
      Resource = "arn:aws:ssm:${var.aws_region}:${data.aws_caller_identity.current.account_id}:parameter${var.api_key_parameter}"
    }]
  })
}

resource "aws_lambda_function" "forwarder" {
  function_name    = local.name
  role             = aws_iam_role.forwarder.arn
  runtime          = "python3.13"
  architectures    = ["arm64"]
  handler          = "forwarder.handler"
  filename         = data.archive_file.function.output_path
  source_code_hash = data.archive_file.function.output_base64sha256
  memory_size      = 256
  timeout          = 60

  environment {
    variables = {
      API_KEY_PARAMETER = var.api_key_parameter
      ENDPOINT          = var.endpoint
      SERVICE_NAMES     = jsonencode(var.log_groups)
    }
  }

  depends_on = [aws_cloudwatch_log_group.forwarder, aws_iam_role_policy.forwarder]
}

resource "aws_lambda_permission" "logs" {
  statement_id   = "cloudwatch-logs"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.forwarder.function_name
  principal      = "logs.amazonaws.com"
  source_account = data.aws_caller_identity.current.account_id
  source_arn     = "arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:*:*"
}

resource "aws_cloudwatch_log_subscription_filter" "forwarded" {
  for_each = var.log_groups

  name            = local.name
  log_group_name  = each.key
  filter_pattern  = ""
  destination_arn = aws_lambda_function.forwarder.arn

  depends_on = [aws_lambda_permission.logs]
}

# CloudFront delivers its access logs to us-east-1 only, and a subscription's function must be in
# the log group's region, so the same function also runs there.
resource "aws_cloudwatch_log_group" "forwarder_us_east_1" {
  provider          = aws.us_east_1
  name              = "/aws/lambda/${local.name}"
  retention_in_days = 30
}

resource "aws_lambda_function" "forwarder_us_east_1" {
  provider         = aws.us_east_1
  function_name    = local.name
  role             = aws_iam_role.forwarder.arn
  runtime          = "python3.13"
  architectures    = ["arm64"]
  handler          = "forwarder.handler"
  filename         = data.archive_file.function.output_path
  source_code_hash = data.archive_file.function.output_base64sha256
  memory_size      = 256
  timeout          = 60

  environment {
    variables = {
      API_KEY_PARAMETER = var.api_key_parameter
      API_KEY_REGION    = var.aws_region
      ENDPOINT          = var.endpoint
      SERVICE_NAMES     = jsonencode(var.us_east_1_log_groups)
    }
  }

  depends_on = [aws_cloudwatch_log_group.forwarder_us_east_1, aws_iam_role_policy.forwarder]
}

resource "aws_lambda_permission" "logs_us_east_1" {
  provider       = aws.us_east_1
  statement_id   = "cloudwatch-logs"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.forwarder_us_east_1.function_name
  principal      = "logs.amazonaws.com"
  source_account = data.aws_caller_identity.current.account_id
  source_arn     = "arn:aws:logs:us-east-1:${data.aws_caller_identity.current.account_id}:log-group:*:*"
}

resource "aws_cloudwatch_log_subscription_filter" "forwarded_us_east_1" {
  provider = aws.us_east_1
  for_each = var.us_east_1_log_groups

  name            = local.name
  log_group_name  = each.key
  filter_pattern  = ""
  destination_arn = aws_lambda_function.forwarder_us_east_1.arn

  depends_on = [aws_lambda_permission.logs_us_east_1]
}
