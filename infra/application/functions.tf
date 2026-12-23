# Eight functions from one package (LLD section 23.1). Each has its own IAM role holding only the
# AWS actions its code calls, and logs in to PostgreSQL only as its own database role.

locals {
  handler_package = "com.bondplatform.dataprocessing.lambda"

  functions = {
    # ReadApiHandler sends the screener warm-up event to the warm-up and every other event to the
    # same API Gateway proxy as ApiGatewayHandler (LLD section 20.10).
    read-api = {
      handler  = "ReadApiHandler"
      timeout  = 29
      reserved = var.reserved_concurrency.read_api
      db_role  = "processing_reader"
      # Every accepted screener origin secret (LLD section 20.10), read from the environment, so
      # the role and network need nothing new. terraform_remote_state drops the persistent
      # output's sensitive mark and the Lambda schema does not mark variables, so it is
      # re-applied here; otherwise plans and applies would print the values.
      environment = {
        API_READ_ROUTES         = "true"
        SCREENER_ORIGIN_SECRETS = sensitive(join(",", local.persistent.screener_origin_secrets))
      }
    }
    submission-api = {
      handler     = "ApiGatewayHandler"
      timeout     = 29
      reserved    = var.reserved_concurrency.submission_api
      db_role     = "processing_submission"
      environment = { API_SUBMISSION_ROUTES = "true" }
    }
    # Its concurrency is capped by the event source mapping instead.
    worker = {
      handler     = "ProcessingQueueHandler"
      timeout     = 900
      reserved    = -1
      db_role     = "processing_worker"
      environment = {}
    }
    outbox-sweeper = {
      handler     = "OutboxSweeperHandler"
      timeout     = 60
      reserved    = 1
      db_role     = "processing_sweeper"
      environment = {}
    }
    retention = {
      handler     = "RetentionHandler"
      timeout     = 300
      reserved    = 1
      db_role     = "processing_retention"
      environment = {}
    }
    # No trigger, route, schedule or Lambda permission: only the owner's "Recompute yields"
    # workflow invokes it, by its live alias (LLD sections 23.1 and 24.8).
    yield-recompute = {
      handler     = "YieldRecomputeHandler"
      timeout     = 900
      reserved    = 1
      db_role     = "processing_yield_recompute"
      environment = {}
    }
    # No trigger, route, schedule or Lambda permission: only the owner's "Reprocess sources"
    # workflow invokes it, by its live alias (LLD sections 23.1 and 25.5). It reads no file.
    source-reprocess = {
      handler     = "SourceReprocessHandler"
      timeout     = 300
      reserved    = 1
      db_role     = "processing_reprocess"
      environment = {}
    }
    # Logs in as the master user from the RDS-managed secret, never with an IAM token.
    migration = {
      handler  = "MigrationHandler"
      timeout  = 300
      reserved = 1
      db_role  = null
      environment = {
        DATABASE_IAM_AUTHENTICATION = "false"
        DATABASE_MASTER_SECRET_ARN  = local.persistent.database_master_secret_arn
      }
    }
  }

  # Every function starts the same application context, so each needs these to start.
  common_environment = {
    DATABASE_URL                = "jdbc:postgresql://${local.persistent.database_address}:${local.persistent.database_port}/${local.persistent.database_name}?sslmode=verify-full&sslrootcert=/var/task/rds/ap-south-1-bundle.pem"
    DATABASE_IAM_AUTHENTICATION = "true"
    FILE_PROCESSING_QUEUE_URL   = aws_sqs_queue.processing.url
    SECURITY_DETAILS_QUEUE_URL  = local.security_details_queue_url
    SOURCE_BUCKETS              = var.source_bucket
    CANONICAL_BUCKET            = local.persistent.canonical_bucket
    EVENT_SOURCE                = var.event_source
    PUBLIC_BASE_URL             = "https://${local.domain}"
    API_READ_ROUTES             = "false"
    API_SUBMISSION_ROUTES       = "false"
  }
}

resource "aws_cloudwatch_log_group" "function" {
  for_each          = local.functions
  name              = "/aws/lambda/${local.name}-${each.key}"
  retention_in_days = 30
}

resource "aws_iam_role" "function" {
  for_each = local.functions
  name     = "${local.name}-${each.key}"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "lambda.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

locals {
  # Each function's own grants beyond logs and network interfaces.
  function_grants = {
    read-api = []
    submission-api = [{
      Sid      = "SendJobsToTheProcessingQueue"
      Effect   = "Allow"
      Action   = ["sqs:SendMessage"]
      Resource = [aws_sqs_queue.processing.arn]
    }]
    worker = [
      {
        Sid      = "ConsumeTheProcessingQueue"
        Effect   = "Allow"
        Action   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:GetQueueAttributes", "sqs:ChangeMessageVisibility"]
        Resource = [aws_sqs_queue.processing.arn]
      },
      {
        Sid      = "SendSecurityDetailsEvents"
        Effect   = "Allow"
        Action   = ["sqs:SendMessage"]
        Resource = [local.security_details_queue_arn]
      },
      {
        Sid      = "ReadFetchedFiles"
        Effect   = "Allow"
        Action   = ["s3:GetObject", "s3:GetObjectVersion"]
        Resource = ["arn:aws:s3:::${var.source_bucket}/${var.source_key_prefix}*"]
      },
      {
        Sid      = "WriteCanonicalFiles"
        Effect   = "Allow"
        Action   = ["s3:PutObject"]
        Resource = ["${local.persistent.canonical_bucket_arn}/canonical/*"]
      },
    ]
    outbox-sweeper = [{
      Sid      = "DeliverPendingEvents"
      Effect   = "Allow"
      Action   = ["sqs:SendMessage"]
      Resource = [aws_sqs_queue.processing.arn, local.security_details_queue_arn]
    }]
    retention       = []
    yield-recompute = []
    source-reprocess = [{
      Sid      = "SendReprocessJobsToTheProcessingQueue"
      Effect   = "Allow"
      Action   = ["sqs:SendMessage"]
      Resource = [aws_sqs_queue.processing.arn]
    }]
    migration = [{
      Sid      = "ReadTheMasterSecret"
      Effect   = "Allow"
      Action   = ["secretsmanager:GetSecretValue"]
      Resource = [local.persistent.database_master_secret_arn]
    }]
  }

  function_policies = {
    for name, function in local.functions : name => {
      Version = "2012-10-17"
      Statement = concat(
        [
          {
            Sid      = "WriteOwnLogs"
            Effect   = "Allow"
            Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
            Resource = ["${aws_cloudwatch_log_group.function[name].arn}:*"]
          },
          # Lambda manages the function's network interfaces in the shared subnets with these;
          # EC2 does not scope them to a resource (the same actions as AWSLambdaVPCAccessExecutionRole).
          {
            Sid      = "ManageVpcNetworkInterfaces"
            Effect   = "Allow"
            Action   = ["ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses"]
            Resource = ["*"]
          },
        ],
        function.db_role == null ? [] : [{
          Sid      = "ConnectAsOwnDatabaseRole"
          Effect   = "Allow"
          Action   = ["rds-db:connect"]
          Resource = ["arn:aws:rds-db:${var.aws_region}:${local.account_id}:dbuser:${local.persistent.database_resource_id}/${function.db_role}"]
        }],
        local.function_grants[name],
      )
    }
  }
}

resource "aws_iam_role_policy" "function" {
  for_each = local.functions
  name     = "least-privilege"
  role     = aws_iam_role.function[each.key].id
  policy   = jsonencode(local.function_policies[each.key])
}

resource "aws_lambda_function" "function" {
  for_each      = local.functions
  function_name = "${local.name}-${each.key}"
  role          = aws_iam_role.function[each.key].arn
  handler       = "${local.handler_package}.${each.value.handler}"
  runtime       = "java25"
  architectures = ["arm64"]
  memory_size   = 1024
  timeout       = each.value.timeout

  s3_bucket        = var.package_bucket
  s3_key           = "releases/${var.deployment_commit}/data-processing-service-lambda.zip"
  source_code_hash = var.package_sha256

  # A version is published on every code or setting change; SnapStart snapshots it then.
  publish = true
  snap_start {
    apply_on = "PublishedVersions"
  }

  reserved_concurrent_executions = each.value.reserved

  vpc_config {
    subnet_ids         = module.network.private_subnet_ids
    security_group_ids = [module.network.lambda_security_group_id]
  }

  environment {
    variables = merge(
      local.common_environment,
      each.value.db_role == null ? {} : { DATABASE_USERNAME = each.value.db_role },
      each.value.environment,
    )
  }

  # Text keeps each stdout line as its own log event, unchanged, so the application's JSON lines
  # and embedded-metric lines reach CloudWatch as written.
  logging_config {
    log_format = "Text"
    log_group  = aws_cloudwatch_log_group.function[each.key].name
  }

  depends_on = [aws_iam_role_policy.function]
}

# Every trigger targets the live alias. Terraform creates it on the first published version; from
# then on the deployment workflow moves it after the migration succeeds (LLD section 23.6).
resource "aws_lambda_alias" "live" {
  for_each         = local.functions
  name             = "live"
  function_name    = aws_lambda_function.function[each.key].function_name
  function_version = aws_lambda_function.function[each.key].version

  lifecycle {
    ignore_changes = [function_version]
  }
}
