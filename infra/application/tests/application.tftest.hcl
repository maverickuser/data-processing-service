# Mocked: no AWS credentials, no real network or persistent state. Plans only.
mock_provider "aws" {
  override_during = plan

  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:ap-south-1:123456789012:log-group:mock" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::123456789012:role/mock" }
  }
  mock_resource "aws_sqs_queue" {
    defaults = {
      arn = "arn:aws:sqs:ap-south-1:123456789012:data-processing-service-file-processing.fifo"
      url = "https://sqs.ap-south-1.amazonaws.com/123456789012/data-processing-service-file-processing.fifo"
    }
  }
  mock_resource "aws_lambda_function" {
    defaults = { version = "1" }
  }
  mock_resource "aws_lambda_alias" {
    defaults = {
      arn        = "arn:aws:lambda:ap-south-1:123456789012:function:mock:live"
      invoke_arn = "arn:aws:apigateway:ap-south-1:lambda:path/2015-03-31/functions/arn:aws:lambda:ap-south-1:123456789012:function:mock:live/invocations"
    }
  }
  mock_resource "aws_apigatewayv2_api" {
    defaults = {
      id            = "abc123"
      execution_arn = "arn:aws:execute-api:ap-south-1:123456789012:abc123"
    }
  }
  mock_resource "aws_apigatewayv2_integration" {
    defaults = { id = "integ1" }
  }
  mock_resource "aws_acm_certificate" {
    defaults = {
      arn = "arn:aws:acm:ap-south-1:123456789012:certificate/00000000-0000-0000-0000-000000000000"
      domain_validation_options = [{
        domain_name           = "processing.kagent.app"
        resource_record_name  = "_validation.processing.kagent.app"
        resource_record_type  = "CNAME"
        resource_record_value = "_validation.acm-validations.aws"
      }]
    }
  }
  mock_resource "aws_sns_topic" {
    defaults = { arn = "arn:aws:sns:ap-south-1:123456789012:data-processing-service-alarms" }
  }
  mock_resource "aws_cloudwatch_event_rule" {
    defaults = { arn = "arn:aws:events:ap-south-1:123456789012:rule/mock" }
  }
}

override_resource {
  target          = aws_iam_role.function["submission-api"]
  override_during = plan
  values          = { arn = "arn:aws:iam::123456789012:role/data-processing-service-submission-api" }
}

override_resource {
  target          = aws_iam_role.function["worker"]
  override_during = plan
  values          = { arn = "arn:aws:iam::123456789012:role/data-processing-service-worker" }
}

override_resource {
  target          = aws_iam_role.function["outbox-sweeper"]
  override_during = plan
  values          = { arn = "arn:aws:iam::123456789012:role/data-processing-service-outbox-sweeper" }
}

override_resource {
  target          = aws_iam_role.function["source-reprocess"]
  override_during = plan
  values          = { arn = "arn:aws:iam::123456789012:role/data-processing-service-source-reprocess" }
}

# Distinct values for the read function's alias, the submission integration and the warm-up rule, so
# the screener assertions can tell them from the other functions', integrations and rules.
override_resource {
  target          = aws_lambda_alias.live["read-api"]
  override_during = plan
  values = {
    arn        = "arn:aws:lambda:ap-south-1:123456789012:function:data-processing-service-read-api:live"
    invoke_arn = "arn:aws:apigateway:ap-south-1:lambda:path/2015-03-31/functions/arn:aws:lambda:ap-south-1:123456789012:function:data-processing-service-read-api:live/invocations"
  }
}

override_resource {
  target          = aws_apigatewayv2_integration.function["submission-api"]
  override_during = plan
  values          = { id = "integ-submission" }
}

override_resource {
  target          = aws_cloudwatch_event_rule.screener_warm_up
  override_during = plan
  values          = { arn = "arn:aws:events:ap-south-1:123456789012:rule/data-processing-service-screener-warm-up" }
}

override_module {
  target = module.network
  outputs = {
    vpc_id                   = "vpc-0123456789abcdef0"
    vpc_cidr                 = "10.20.0.0/16"
    private_subnet_ids       = ["subnet-0aaaaaaaaaaaaaaaa", "subnet-0bbbbbbbbbbbbbbbb"]
    lambda_security_group_id = "sg-0123456789abcdef0"
  }
}

override_data {
  target = data.terraform_remote_state.persistent
  values = {
    outputs = {
      database_address           = "data-processing-service.abc.ap-south-1.rds.amazonaws.com"
      database_port              = 5432
      database_name              = "data_processing"
      database_resource_id       = "db-ABCDEFGHIJKLMNOP"
      database_master_secret_arn = "arn:aws:secretsmanager:ap-south-1:123456789012:secret:rds!db-1234-AbCdEf"
      database_security_group_id = "sg-0dddddddddddddddd"
      canonical_bucket           = "data-processing-service-canonical"
      canonical_bucket_arn       = "arn:aws:s3:::data-processing-service-canonical"
      screener_origin_secrets    = ["test-generation-1-not-a-secret", "test-generation-2-not-a-secret"]
      database_identifier        = "data-processing-service"
    }
  }
}

variables {
  hosted_zone_id    = "Z1234567890"
  deployment_commit = "0123456789abcdef0123456789abcdef01234567"
  package_sha256    = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
}

run "migration_stage_has_no_live_triggers" {
  command = plan
  variables {
    enable_live_triggers = false
  }

  assert {
    condition = (
      length(aws_apigatewayv2_route.read) == 0 &&
      length(aws_apigatewayv2_route.submission) == 0 &&
      length(aws_lambda_permission.api) == 0 &&
      length(aws_lambda_permission.api_docs) == 0 &&
      length(aws_lambda_event_source_mapping.worker) == 0 &&
      length(aws_cloudwatch_event_target.schedule) == 0 &&
      length(aws_lambda_permission.schedule) == 0 &&
      length(aws_apigatewayv2_route.screener) == 0 &&
      length(aws_cloudwatch_event_target.screener_warm_up) == 0 &&
      length(aws_lambda_permission.screener_warm_up) == 0 &&
      length(aws_apigatewayv2_stage.default.route_settings) == 0
    )
    error_message = "No API route, queue consumer, or scheduled target can invoke a runtime function before migration, even with enable_screener_triggers on."
  }
}

run "eight_snapstart_functions_in_the_shared_private_subnets" {
  command = plan

  assert {
    condition     = keys(aws_lambda_function.function) == ["migration", "outbox-sweeper", "read-api", "retention", "source-reprocess", "submission-api", "worker", "yield-recompute"]
    error_message = "There are exactly eight functions."
  }

  assert {
    condition = alltrue([for f in aws_lambda_function.function : (
      f.runtime == "java25" && tolist(f.architectures) == tolist(["arm64"]) && f.memory_size == 1024 && f.publish &&
      one(f.snap_start).apply_on == "PublishedVersions" &&
      one(f.vpc_config).subnet_ids == toset(["subnet-0aaaaaaaaaaaaaaaa", "subnet-0bbbbbbbbbbbbbbbb"]) &&
      one(f.vpc_config).security_group_ids == toset(["sg-0123456789abcdef0"]) &&
      f.s3_bucket == "data-processing-service-artifacts" &&
      f.s3_key == "releases/0123456789abcdef0123456789abcdef01234567/data-processing-service-lambda.zip"
    )])
    error_message = "Every function runs the released package on java25 arm64 with SnapStart in the shared private subnets."
  }

  assert {
    condition = (
      aws_lambda_function.function["read-api"].handler == "com.bondplatform.dataprocessing.lambda.ReadApiHandler" &&
      aws_lambda_function.function["submission-api"].handler == "com.bondplatform.dataprocessing.lambda.ApiGatewayHandler" &&
      aws_lambda_function.function["worker"].handler == "com.bondplatform.dataprocessing.lambda.ProcessingQueueHandler" &&
      aws_lambda_function.function["outbox-sweeper"].handler == "com.bondplatform.dataprocessing.lambda.OutboxSweeperHandler" &&
      aws_lambda_function.function["retention"].handler == "com.bondplatform.dataprocessing.lambda.RetentionHandler" &&
      aws_lambda_function.function["yield-recompute"].handler == "com.bondplatform.dataprocessing.lambda.YieldRecomputeHandler" &&
      aws_lambda_function.function["source-reprocess"].handler == "com.bondplatform.dataprocessing.lambda.SourceReprocessHandler" &&
      aws_lambda_function.function["migration"].handler == "com.bondplatform.dataprocessing.lambda.MigrationHandler"
    )
    error_message = "Each function has its own handler."
  }

  assert {
    condition = (
      aws_lambda_function.function["read-api"].timeout == 29 && aws_lambda_function.function["read-api"].reserved_concurrent_executions == 10 &&
      aws_lambda_function.function["submission-api"].timeout == 29 && aws_lambda_function.function["submission-api"].reserved_concurrent_executions == 5 &&
      aws_lambda_function.function["worker"].timeout == 900 &&
      aws_lambda_function.function["outbox-sweeper"].timeout == 60 && aws_lambda_function.function["outbox-sweeper"].reserved_concurrent_executions == 1 &&
      aws_lambda_function.function["retention"].timeout == 300 && aws_lambda_function.function["retention"].reserved_concurrent_executions == 1 &&
      aws_lambda_function.function["yield-recompute"].timeout == 900 && aws_lambda_function.function["yield-recompute"].reserved_concurrent_executions == 1 &&
      aws_lambda_function.function["source-reprocess"].timeout == 300 && aws_lambda_function.function["source-reprocess"].reserved_concurrent_executions == 1 &&
      aws_lambda_function.function["migration"].timeout == 300 && aws_lambda_function.function["migration"].reserved_concurrent_executions == 1
    )
    error_message = "Timeouts and concurrency follow LLD section 23.1."
  }

  assert {
    condition     = alltrue([for name, alias in aws_lambda_alias.live : alias.name == "live" && alias.function_version == "1"])
    error_message = "Every function has a live alias on its first published version."
  }
}

run "each_function_serves_only_its_routes_and_logs_in_as_its_own_role" {
  command = plan

  assert {
    condition = alltrue([for name, f in aws_lambda_function.function : (
      one(f.environment).variables["API_READ_ROUTES"] == (name == "read-api" ? "true" : "false") &&
      one(f.environment).variables["API_SUBMISSION_ROUTES"] == (name == "submission-api" ? "true" : "false")
    )])
    error_message = "Only the read function serves read routes and only the submission function serves the submission route."
  }

  assert {
    condition = (
      one(aws_lambda_function.function["read-api"].environment).variables["DATABASE_USERNAME"] == "processing_reader" &&
      one(aws_lambda_function.function["submission-api"].environment).variables["DATABASE_USERNAME"] == "processing_submission" &&
      one(aws_lambda_function.function["worker"].environment).variables["DATABASE_USERNAME"] == "processing_worker" &&
      one(aws_lambda_function.function["outbox-sweeper"].environment).variables["DATABASE_USERNAME"] == "processing_sweeper" &&
      one(aws_lambda_function.function["retention"].environment).variables["DATABASE_USERNAME"] == "processing_retention" &&
      one(aws_lambda_function.function["yield-recompute"].environment).variables["DATABASE_USERNAME"] == "processing_yield_recompute" &&
      one(aws_lambda_function.function["source-reprocess"].environment).variables["DATABASE_USERNAME"] == "processing_reprocess" &&
      !contains(keys(one(aws_lambda_function.function["migration"].environment).variables), "DATABASE_USERNAME")
    )
    error_message = "Each function logs in as its own database role; the migration function as the master user from the secret."
  }

  assert {
    condition = alltrue([for name, f in aws_lambda_function.function : (
      one(f.environment).variables["DATABASE_URL"] == "jdbc:postgresql://data-processing-service.abc.ap-south-1.rds.amazonaws.com:5432/data_processing?sslmode=verify-full&sslrootcert=/var/task/rds/ap-south-1-bundle.pem" &&
      one(f.environment).variables["DATABASE_IAM_AUTHENTICATION"] == (name == "migration" ? "false" : "true") &&
      contains(keys(one(f.environment).variables), "DATABASE_MASTER_SECRET_ARN") == (name == "migration") &&
      !contains(keys(one(f.environment).variables), "DATABASE_PASSWORD")
    )])
    error_message = "Every function verifies the server certificate; only the migration function knows the master secret, and none holds a password."
  }

  assert {
    condition = alltrue([for f in aws_lambda_function.function : (
      one(f.environment).variables["FILE_PROCESSING_QUEUE_URL"] == "https://sqs.ap-south-1.amazonaws.com/123456789012/data-processing-service-file-processing.fifo" &&
      one(f.environment).variables["SECURITY_DETAILS_QUEUE_URL"] == "https://sqs.ap-south-1.amazonaws.com/123456789012/data-fetch-service-ingress" &&
      one(f.environment).variables["SOURCE_BUCKETS"] == "data-fetch-service-artifacts" &&
      one(f.environment).variables["CANONICAL_BUCKET"] == "data-processing-service-canonical" &&
      one(f.environment).variables["EVENT_SOURCE"] == "urn:bond-platform:structured-file-processing:prod" &&
      one(f.environment).variables["PUBLIC_BASE_URL"] == "https://processing.kagent.app"
    )])
    error_message = "Every function gets the settings its application context needs to start."
  }
}

# I-ADM-07b (decision 0011, LLD sections 20.10 and 23.1). Only the read function's entry point
# changes; its routes, role and settings are those asserted elsewhere in this file.
run "the_read_function_runs_read_api_handler_and_submission_keeps_api_gateway_handler" {
  command = plan

  assert {
    condition     = aws_lambda_function.function["read-api"].handler == "com.bondplatform.dataprocessing.lambda.ReadApiHandler"
    error_message = "The read function's entry point is ReadApiHandler, which also takes the screener warm-up event."
  }

  assert {
    condition     = aws_lambda_function.function["submission-api"].handler == "com.bondplatform.dataprocessing.lambda.ApiGatewayHandler"
    error_message = "The submission function keeps ApiGatewayHandler."
  }
}

# I-ADM-07a (decision 0011, LLD section 20.10). The role and network assertions above and below
# are unchanged: the read function reads the values from its environment, never from SSM.
run "only_the_read_function_has_the_screener_origin_secrets" {
  command = plan

  assert {
    condition     = one(aws_lambda_function.function["read-api"].environment).variables["SCREENER_ORIGIN_SECRETS"] == "test-generation-1-not-a-secret,test-generation-2-not-a-secret"
    error_message = "The read function gets every accepted value from the persistent root, comma-separated."
  }

  # The stand-in remote state is unmarked, as the real one is: terraform_remote_state drops the
  # output's sensitive mark, so this root must apply it again or plans print the values.
  assert {
    condition     = issensitive(one(aws_lambda_function.function["read-api"].environment).variables["SCREENER_ORIGIN_SECRETS"])
    error_message = "SCREENER_ORIGIN_SECRETS must be sensitive, so no plan or apply log prints it."
  }

  assert {
    condition = alltrue([for name, f in aws_lambda_function.function : (
      contains(keys(one(f.environment).variables), "SCREENER_ORIGIN_SECRETS") == (name == "read-api")
    )])
    error_message = "No function but the read function holds the origin secrets."
  }
}

run "each_role_holds_only_the_actions_its_function_uses" {
  command = plan

  assert {
    condition = {
      for name, policy in aws_iam_role_policy.function : name => sort(flatten([for s in jsondecode(policy.policy).Statement : s.Action]))
      } == {
      "read-api"         = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect"])
      "retention"        = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect"])
      "submission-api"   = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect", "sqs:SendMessage"])
      "outbox-sweeper"   = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect", "sqs:SendMessage"])
      "worker"           = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect", "sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:GetQueueAttributes", "sqs:ChangeMessageVisibility", "sqs:SendMessage", "s3:GetObject", "s3:GetObjectVersion", "s3:PutObject"])
      "yield-recompute"  = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect"])
      "source-reprocess" = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "rds-db:connect", "sqs:SendMessage"])
      "migration"        = sort(["logs:CreateLogStream", "logs:PutLogEvents", "ec2:CreateNetworkInterface", "ec2:DescribeNetworkInterfaces", "ec2:DescribeSubnets", "ec2:DeleteNetworkInterface", "ec2:AssignPrivateIpAddresses", "ec2:UnassignPrivateIpAddresses", "secretsmanager:GetSecretValue"])
    }
    error_message = "A function role holds an action its code does not use, or lacks one it does."
  }

  assert {
    condition = alltrue([for name, policy in aws_iam_role_policy.function : alltrue([
      for s in jsondecode(policy.policy).Statement : s.Effect == "Allow" && (s.Resource != ["*"] || s.Sid == "ManageVpcNetworkInterfaces")
    ])])
    error_message = "Only the network-interface actions, which EC2 cannot scope, may use a wildcard resource."
  }

  assert {
    condition = {
      for name, policy in aws_iam_role_policy.function : name => one([for s in jsondecode(policy.policy).Statement : s.Resource if s.Sid == "ConnectAsOwnDatabaseRole"])
      if name != "migration"
      } == {
      "read-api"         = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_reader"]
      "submission-api"   = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_submission"]
      "worker"           = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_worker"]
      "outbox-sweeper"   = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_sweeper"]
      "retention"        = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_retention"]
      "yield-recompute"  = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_yield_recompute"]
      "source-reprocess" = ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_reprocess"]
    }
    error_message = "Each function may connect only as its own database role."
  }

  assert {
    condition = (
      one([for s in jsondecode(aws_iam_role_policy.function["migration"].policy).Statement : s.Resource if s.Sid == "ReadTheMasterSecret"]) == ["arn:aws:secretsmanager:ap-south-1:123456789012:secret:rds!db-1234-AbCdEf"] &&
      one([for s in jsondecode(aws_iam_role_policy.function["submission-api"].policy).Statement : s.Resource if s.Sid == "SendJobsToTheProcessingQueue"]) == ["arn:aws:sqs:ap-south-1:123456789012:data-processing-service-file-processing.fifo"] &&
      one([for s in jsondecode(aws_iam_role_policy.function["worker"].policy).Statement : s.Resource if s.Sid == "SendSecurityDetailsEvents"]) == ["arn:aws:sqs:ap-south-1:123456789012:data-fetch-service-ingress"] &&
      one([for s in jsondecode(aws_iam_role_policy.function["worker"].policy).Statement : s.Resource if s.Sid == "ReadFetchedFiles"]) == ["arn:aws:s3:::data-fetch-service-artifacts/runs/*"] &&
      one([for s in jsondecode(aws_iam_role_policy.function["worker"].policy).Statement : s.Resource if s.Sid == "WriteCanonicalFiles"]) == ["arn:aws:s3:::data-processing-service-canonical/canonical/*"]
    )
    error_message = "Grants name only the secret, queues, and key prefixes each function uses."
  }

  assert {
    condition = alltrue([for name, role in aws_iam_role.function :
      jsondecode(role.assume_role_policy).Statement[0].Principal == { Service = "lambda.amazonaws.com" }
    ])
    error_message = "Only Lambda may assume a function role."
  }
}

run "processing_queue_orders_retries_and_admits_only_its_senders" {
  command = plan

  assert {
    condition = (
      aws_sqs_queue.processing.fifo_queue && !aws_sqs_queue.processing.content_based_deduplication &&
      aws_sqs_queue.processing.visibility_timeout_seconds == 960 &&
      jsondecode(aws_sqs_queue.processing.redrive_policy).maxReceiveCount == 3 &&
      aws_sqs_queue.processing_dlq.fifo_queue &&
      aws_sqs_queue.processing.sqs_managed_sse_enabled && aws_sqs_queue.processing_dlq.sqs_managed_sse_enabled
    )
    error_message = "FIFO with outbox-ID deduplication, a 16-minute visibility timeout, and three receives before the encrypted DLQ."
  }

  assert {
    condition = (
      aws_lambda_event_source_mapping.worker[0].batch_size == 1 &&
      one(aws_lambda_event_source_mapping.worker[0].scaling_config).maximum_concurrency == 10 &&
      aws_lambda_event_source_mapping.worker[0].function_response_types == toset(["ReportBatchItemFailures"])
    )
    error_message = "The worker takes one message at a time, at most ten at once, and reports failures per message."
  }

  assert {
    condition = (
      local.processing_queue_policy.Statement[0].Effect == "Deny" &&
      local.processing_queue_policy.Statement[0].Condition.Bool["aws:SecureTransport"] == "false" &&
      local.processing_queue_policy.Statement[1].Effect == "Deny" &&
      local.processing_queue_policy.Statement[1].Action == "sqs:SendMessage" &&
      toset(local.processing_queue_policy.Statement[1].Condition.ArnNotEquals["aws:PrincipalArn"]) == toset([
        "arn:aws:iam::123456789012:role/data-processing-service-submission-api",
        "arn:aws:iam::123456789012:role/data-processing-service-outbox-sweeper",
        "arn:aws:iam::123456789012:role/data-processing-service-source-reprocess",
      ])
    )
    error_message = "The queue refuses plain HTTP, and only the submission function, the sweeper and the source reprocess may send to it."
  }

  assert {
    condition     = aws_sqs_queue_policy.processing.policy == jsonencode(local.processing_queue_policy)
    error_message = "The queue carries exactly the policy asserted above."
  }
}

run "public_reads_and_signed_submission_at_the_custom_domain" {
  command = plan

  assert {
    condition     = aws_apigatewayv2_api.http.disable_execute_api_endpoint
    error_message = "The default execute-api hostname must be off."
  }

  assert {
    condition = (
      length(aws_apigatewayv2_route.read) == 11 &&
      length([for key in keys(aws_apigatewayv2_route.read) : key if startswith(key, "GET /docs")]) == 5 &&
      alltrue([for key, route in aws_apigatewayv2_route.read : (startswith(key, "GET /v1/") || key == "GET /docs" || startswith(key, "GET /docs/")) && route.authorization_type == "NONE"])
    )
    error_message = "The six read routes and the five documentation routes are GET and have no authorizer."
  }

  assert {
    condition     = aws_apigatewayv2_route.submission[0].route_key == "POST /v1/event-ingestions" && aws_apigatewayv2_route.submission[0].authorization_type == "AWS_IAM"
    error_message = "The submission route requires SigV4."
  }

  assert {
    condition = (
      one(aws_apigatewayv2_stage.default.default_route_settings).throttling_rate_limit == 20 &&
      one(aws_apigatewayv2_stage.default.default_route_settings).throttling_burst_limit == 40 &&
      one([for s in aws_apigatewayv2_stage.default.route_settings : s if s.route_key == "POST /v1/event-ingestions"]).throttling_rate_limit == 5
    )
    error_message = "The API is throttled."
  }

  assert {
    condition = (
      aws_lambda_permission.api["read-api"].source_arn == "arn:aws:execute-api:ap-south-1:123456789012:abc123/*/GET/v1/*" &&
      aws_lambda_permission.api["submission-api"].source_arn == "arn:aws:execute-api:ap-south-1:123456789012:abc123/*/POST/v1/event-ingestions" &&
      alltrue([for p in aws_lambda_permission.api : p.qualifier == "live"]) &&
      aws_lambda_permission.api_docs[0].source_arn == "arn:aws:execute-api:ap-south-1:123456789012:abc123/*/GET/docs*" &&
      aws_lambda_permission.api_docs[0].qualifier == "live"
    )
    error_message = "Each API function admits only its own method and paths, on the live alias."
  }

  assert {
    condition     = one(aws_apigatewayv2_domain_name.api.domain_name_configuration).security_policy == "TLS_1_2" && aws_apigatewayv2_domain_name.api.domain_name == "processing.kagent.app"
    error_message = "The custom domain requires TLS 1.2."
  }

  assert {
    condition     = !strcontains(aws_apigatewayv2_stage.default.access_log_settings[0].format, "querystring") && !strcontains(aws_apigatewayv2_stage.default.access_log_settings[0].format, "path")
    error_message = "Access logs record the route, not request values."
  }
}

run "schedules_and_alarms" {
  command = plan

  assert {
    condition = (
      aws_cloudwatch_event_rule.schedule["outbox-sweeper"].schedule_expression == "cron(30 16 * * ? *)" &&
      aws_cloudwatch_event_rule.schedule["retention"].schedule_expression == "cron(30 21 ? * SAT *)" &&
      alltrue([for p in aws_lambda_permission.schedule : p.principal == "events.amazonaws.com" && p.qualifier == "live"])
    )
    error_message = "The sweeper runs daily and retention weekly, each invoked only by its rule."
  }

  assert {
    condition = (
      length(aws_cloudwatch_metric_alarm.function_errors) == 7 &&
      !contains(keys(aws_cloudwatch_metric_alarm.function_errors), "source-reprocess") &&
      aws_cloudwatch_metric_alarm.outbox_backlog.threshold == 600 && aws_cloudwatch_metric_alarm.outbox_backlog.period == 86400 && aws_cloudwatch_metric_alarm.outbox_backlog.treat_missing_data == "breaching" &&
      aws_cloudwatch_metric_alarm.failed_jobs.dimensions["Outcome"] == "FAILED" && length(aws_cloudwatch_metric_alarm.failed_jobs.dimensions) == 1 &&
      aws_cloudwatch_metric_alarm.stuck_jobs.metric_name == "StuckJobsFailed" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.alarm_name == "data-processing-service-yield-calculation-errors" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.namespace == "BondPlatform/DataProcessing" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.metric_name == "YieldComputation" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.dimensions == tomap({ Outcome = "CALCULATION_ERROR" }) &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.statistic == "Sum" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.period == 300 &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.evaluation_periods == 1 &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.comparison_operator == "GreaterThanThreshold" &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.threshold == 0 &&
      aws_cloudwatch_metric_alarm.yield_calculation_errors.treat_missing_data == "notBreaching" &&
      contains(aws_cloudwatch_metric_alarm.yield_calculation_errors.alarm_actions, "arn:aws:sns:ap-south-1:123456789012:data-processing-service-alarms") &&
      strcontains(aws_cloudwatch_metric_alarm.yield_calculation_errors.alarm_description, "LLD section 24.9, runbook") &&
      aws_cloudwatch_metric_alarm.dead_letters.threshold == 0
    )
    error_message = "Alarms cover function errors, the DLQ, failed and stuck jobs, the outbox backlog, and API 5xx."
  }

  assert {
    condition = (
      alltrue([for name, alarm in aws_cloudwatch_metric_alarm.function_errors : alarm.dimensions["FunctionName"] == "data-processing-service-${name}"]) &&
      aws_cloudwatch_metric_alarm.api_5xx.metric_name == "5xx" &&
      aws_cloudwatch_metric_alarm.api_5xx.dimensions["ApiId"] == "abc123" &&
      aws_cloudwatch_metric_alarm.api_5xx.dimensions["Stage"] == "$default"
    )
    error_message = "Each error alarm watches its own function, and the 5xx alarm watches this API's stage."
  }

  assert {
    condition = (
      alltrue([for c in aws_lambda_function_event_invoke_config.schedule : c.qualifier == "live"]) &&
      aws_lambda_function_event_invoke_config.schedule["outbox-sweeper"].maximum_retry_attempts == 2 &&
      aws_lambda_function_event_invoke_config.schedule["retention"].maximum_retry_attempts == 0
    )
    error_message = "Lambda retries a failed sweep twice and adds no retries to retention."
  }

  assert {
    condition     = length(aws_sns_topic_subscription.email) == 0
    error_message = "No one is subscribed until an alert recipient is given."
  }
}

# I-ADM-07c (decision 0011, LLD sections 20.10, 23.2 and 23.6): the screener routes, their
# throttles, the warm-up and the alarms (two per route and the credit alarm), with enable_screener_triggers at its default.
# I-ADM-07d, function part (decision 0020, LLD sections 23.1, 23.5 and 24.8): the yield recompute
# function is invoked by hand only. Nothing can start it: no schedule, rule, target, queue mapping,
# API route or integration, and no Lambda permission for any caller.
run "yield_recompute_function_has_no_trigger_route_or_permission" {
  command = plan

  assert {
    condition = (
      aws_lambda_function.function["yield-recompute"].handler == "com.bondplatform.dataprocessing.lambda.YieldRecomputeHandler" &&
      aws_lambda_function.function["yield-recompute"].timeout == 900 &&
      aws_lambda_function.function["yield-recompute"].memory_size == 1024 &&
      aws_lambda_function.function["yield-recompute"].reserved_concurrent_executions == 1 &&
      aws_lambda_alias.live["yield-recompute"].name == "live"
    )
    error_message = "The yield recompute function runs YieldRecomputeHandler for 900 seconds at 1,024 MB with reserved concurrency 1, behind a live alias."
  }

  assert {
    condition = (
      !contains(keys(aws_cloudwatch_event_rule.schedule), "yield-recompute") &&
      !contains(keys(aws_cloudwatch_event_target.schedule), "yield-recompute") &&
      !contains(keys(aws_lambda_permission.schedule), "yield-recompute") &&
      !contains(keys(aws_lambda_function_event_invoke_config.schedule), "yield-recompute") &&
      !contains(keys(aws_apigatewayv2_integration.function), "yield-recompute") &&
      !contains(keys(aws_lambda_permission.api), "yield-recompute") &&
      aws_lambda_permission.screener_warm_up[0].function_name != aws_lambda_function.function["yield-recompute"].function_name &&
      aws_lambda_function_event_invoke_config.screener_warm_up.function_name != aws_lambda_function.function["yield-recompute"].function_name
    )
    error_message = "No schedule, API integration, queue consumer or Lambda permission may point at the yield recompute function."
  }

  assert {
    condition = (
      one([for s in jsondecode(aws_iam_role_policy.function["yield-recompute"].policy).Statement : s.Resource if s.Sid == "ConnectAsOwnDatabaseRole"]) == ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_yield_recompute"] &&
      !contains(flatten([for s in jsondecode(aws_iam_role_policy.function["yield-recompute"].policy).Statement : s.Action]), "sqs:SendMessage") &&
      !contains(flatten([for s in jsondecode(aws_iam_role_policy.function["yield-recompute"].policy).Statement : s.Action]), "s3:GetObject")
    )
    error_message = "The yield recompute function may connect only as processing_yield_recompute and holds no queue or bucket permission."
  }

  assert {
    condition     = output.function_names["yield-recompute"] == "data-processing-service-yield-recompute" && output.alias_name == "live"
    error_message = "The recompute workflow finds the function by this output and invokes its live alias."
  }
}

# I-ADM-07e (decision 0026, LLD sections 23.1, 25.6 and 25.7): the source reprocess function is
# invoked by the owner's workflow only. Nothing can start it, its role sends only to the processing
# queue and connects only as processing_reprocess, it holds no S3 action, and it has no alarm.
run "source_reprocess_function_has_no_trigger_and_a_least_privilege_role" {
  command = plan

  assert {
    condition = (
      aws_lambda_function.function["source-reprocess"].handler == "com.bondplatform.dataprocessing.lambda.SourceReprocessHandler" &&
      aws_lambda_function.function["source-reprocess"].timeout == 300 &&
      aws_lambda_function.function["source-reprocess"].memory_size == 1024 &&
      aws_lambda_function.function["source-reprocess"].reserved_concurrent_executions == 1 &&
      aws_lambda_alias.live["source-reprocess"].name == "live"
    )
    error_message = "The source reprocess function runs SourceReprocessHandler for 300 seconds with reserved concurrency 1, behind a live alias."
  }

  assert {
    condition = (
      !contains(keys(aws_cloudwatch_event_rule.schedule), "source-reprocess") &&
      !contains(keys(aws_cloudwatch_event_target.schedule), "source-reprocess") &&
      !contains(keys(aws_lambda_permission.schedule), "source-reprocess") &&
      !contains(keys(aws_lambda_function_event_invoke_config.schedule), "source-reprocess") &&
      !contains(keys(aws_apigatewayv2_integration.function), "source-reprocess") &&
      !contains(keys(aws_lambda_permission.api), "source-reprocess") &&
      aws_lambda_permission.screener_warm_up[0].function_name != aws_lambda_function.function["source-reprocess"].function_name &&
      aws_lambda_function_event_invoke_config.screener_warm_up.function_name != aws_lambda_function.function["source-reprocess"].function_name
    )
    error_message = "No schedule, API integration, queue mapping or Lambda permission may point at the source reprocess function."
  }

  assert {
    condition = (
      one([for s in jsondecode(aws_iam_role_policy.function["source-reprocess"].policy).Statement : s.Resource if s.Sid == "ConnectAsOwnDatabaseRole"]) == ["arn:aws:rds-db:ap-south-1:123456789012:dbuser:db-ABCDEFGHIJKLMNOP/processing_reprocess"] &&
      one([for s in jsondecode(aws_iam_role_policy.function["source-reprocess"].policy).Statement : s.Resource if s.Sid == "SendReprocessJobsToTheProcessingQueue"]) == ["arn:aws:sqs:ap-south-1:123456789012:data-processing-service-file-processing.fifo"] &&
      length([for a in flatten([for s in jsondecode(aws_iam_role_policy.function["source-reprocess"].policy).Statement : s.Action]) : a if startswith(a, "s3:")]) == 0 &&
      length([for a in flatten([for s in jsondecode(aws_iam_role_policy.function["source-reprocess"].policy).Statement : s.Action]) : a if startswith(a, "sqs:")]) == 1
    )
    error_message = "The source reprocess role may send only to the processing queue and connect only as processing_reprocess, with no S3 action."
  }

  assert {
    condition     = output.function_names["source-reprocess"] == "data-processing-service-source-reprocess"
    error_message = "The reprocess workflow finds the function by this output and invokes its live alias."
  }
}

run "screener_routes_are_public_read_routes_with_their_own_throttle_and_no_cors" {
  command = plan

  assert {
    condition = (
      keys(aws_apigatewayv2_route.screener) == ["GET /v1/screener/bonds", "GET /v1/screener/bonds/{isin}", "GET /v1/screener/bonds/{isin}/position", "GET /v1/screener/bonds/{isin}/volumes", "GET /v1/screener/facets"] &&
      alltrue([for route in aws_apigatewayv2_route.screener : route.authorization_type == "NONE" && route.target == "integrations/integ1"]) &&
      aws_apigatewayv2_integration.function["read-api"].integration_uri == "arn:aws:apigateway:ap-south-1:lambda:path/2015-03-31/functions/arn:aws:lambda:ap-south-1:123456789012:function:data-processing-service-read-api:live/invocations"
    )
    error_message = "The five screener routes are GET, have no authorizer, and go to the read function's live alias."
  }

  assert {
    condition = {
      for s in aws_apigatewayv2_stage.default.route_settings : s.route_key => [s.throttling_rate_limit, s.throttling_burst_limit]
      } == {
      "GET /v1/screener/bonds"                 = [10, 20]
      "GET /v1/screener/bonds/{isin}"          = [10, 20]
      "GET /v1/screener/bonds/{isin}/position" = [10, 20]
      "GET /v1/screener/bonds/{isin}/volumes"  = [10, 20]
      "GET /v1/screener/facets"                = [10, 20]
      "POST /v1/event-ingestions"              = [5, 10]
    }
    error_message = "Each screener route is throttled at 10 per second, burst 20, and the submission route keeps its own limit."
  }

  assert {
    condition = (
      one(aws_apigatewayv2_stage.default.default_route_settings).throttling_rate_limit == 20 &&
      one(aws_apigatewayv2_stage.default.default_route_settings).throttling_burst_limit == 40
    )
    error_message = "The stage, and so every other read route, stays at 20 per second, burst 40."
  }

  assert {
    condition     = length(aws_apigatewayv2_api.http.cors_configuration) == 0
    error_message = "The API has no CORS configuration: browsers reach the screener same-origin through CloudFront."
  }

  assert {
    condition     = aws_lambda_permission.api["read-api"].source_arn == "arn:aws:execute-api:ap-south-1:123456789012:abc123/*/GET/v1/*"
    error_message = "The read function's existing API permission covers the screener routes; no wider one is added."
  }
}

run "screener_warm_up_invokes_the_live_read_alias_every_five_minutes_without_retries" {
  command = plan

  assert {
    condition = (
      aws_cloudwatch_event_rule.screener_warm_up.schedule_expression == "rate(5 minutes)" &&
      aws_cloudwatch_event_target.screener_warm_up[0].rule == "data-processing-service-screener-warm-up" &&
      aws_cloudwatch_event_target.screener_warm_up[0].arn == "arn:aws:lambda:ap-south-1:123456789012:function:data-processing-service-read-api:live" &&
      jsondecode(aws_cloudwatch_event_target.screener_warm_up[0].input) == { screenerWarmUp = true }
    )
    error_message = "Every 5 minutes the rule sends exactly {\"screenerWarmUp\": true} to the read function's live alias."
  }

  assert {
    condition = (
      one(aws_cloudwatch_event_target.screener_warm_up[0].retry_policy).maximum_retry_attempts == 0 &&
      one(aws_cloudwatch_event_target.screener_warm_up[0].retry_policy).maximum_event_age_in_seconds == 300 &&
      aws_lambda_function_event_invoke_config.screener_warm_up.function_name == "data-processing-service-read-api" &&
      aws_lambda_function_event_invoke_config.screener_warm_up.qualifier == "live" &&
      aws_lambda_function_event_invoke_config.screener_warm_up.maximum_retry_attempts == 0 &&
      aws_lambda_function_event_invoke_config.screener_warm_up.maximum_event_age_in_seconds == 300
    )
    error_message = "Neither EventBridge nor Lambda retries a warm-up, and an event older than 300 seconds is dropped."
  }

  assert {
    condition = (
      length(aws_lambda_permission.screener_warm_up) == 1 &&
      aws_lambda_permission.screener_warm_up[0].principal == "events.amazonaws.com" &&
      aws_lambda_permission.screener_warm_up[0].action == "lambda:InvokeFunction" &&
      aws_lambda_permission.screener_warm_up[0].function_name == "data-processing-service-read-api" &&
      aws_lambda_permission.screener_warm_up[0].qualifier == "live" &&
      aws_lambda_permission.screener_warm_up[0].source_arn == "arn:aws:events:ap-south-1:123456789012:rule/data-processing-service-screener-warm-up"
    )
    error_message = "Only the warm-up rule may invoke the read function's live alias through EventBridge."
  }
}

run "screener_triggers_wait_for_enable_screener_triggers" {
  command = plan
  variables {
    enable_screener_triggers = false
  }

  assert {
    condition = (
      length(aws_apigatewayv2_route.screener) == 0 &&
      length(aws_cloudwatch_event_target.screener_warm_up) == 0 &&
      length(aws_lambda_permission.screener_warm_up) == 0 &&
      [for s in aws_apigatewayv2_stage.default.route_settings : s.route_key] == ["POST /v1/event-ingestions"]
    )
    error_message = "Before promotion neither screener route, nor its throttle, nor the warm-up target or permission exists."
  }

  assert {
    condition = (
      length(aws_apigatewayv2_route.read) == 11 &&
      length(aws_apigatewayv2_route.submission) == 1 &&
      length(aws_lambda_event_source_mapping.worker) == 1 &&
      length(aws_cloudwatch_event_target.schedule) == 2 &&
      length(aws_lambda_permission.api) == 2
    )
    error_message = "The existing triggers stay live while the screener's wait."
  }
}

run "screener_alarms_follow_the_design" {
  command = plan

  assert {
    condition = (
      keys(aws_cloudwatch_metric_alarm.screener_latency) == ["bond", "bonds", "facets", "position", "volumes"] &&
      keys(aws_cloudwatch_metric_alarm.screener_5xx) == ["bond", "bonds", "facets", "position", "volumes"]
    )
    error_message = "Each of the five screener routes, the position route included (decision 0025), has exactly one latency and one 5xx alarm."
  }

  assert {
    condition = alltrue([for route in ["bond", "bonds", "facets", "position", "volumes"] : (
      aws_cloudwatch_metric_alarm.screener_latency[route].alarm_name == "data-processing-service-screener-${route}-latency" &&
      aws_cloudwatch_metric_alarm.screener_latency[route].namespace == "BondPlatform/DataProcessing" &&
      aws_cloudwatch_metric_alarm.screener_latency[route].metric_name == "ScreenerLatency" &&
      aws_cloudwatch_metric_alarm.screener_latency[route].dimensions == tomap({ Route = route, Refreshed = "false" }) &&
      aws_cloudwatch_metric_alarm.screener_latency[route].extended_statistic == "p95" &&
      aws_cloudwatch_metric_alarm.screener_latency[route].period == 60 &&
      aws_cloudwatch_metric_alarm.screener_latency[route].evaluation_periods == 5 &&
      aws_cloudwatch_metric_alarm.screener_latency[route].datapoints_to_alarm == 3 &&
      aws_cloudwatch_metric_alarm.screener_latency[route].comparison_operator == "GreaterThanThreshold" &&
      aws_cloudwatch_metric_alarm.screener_latency[route].threshold == 300 &&
      aws_cloudwatch_metric_alarm.screener_latency[route].treat_missing_data == "notBreaching"
    )])
    error_message = "Each route's latency alarm fires when p95 of copy-served requests is over 300 ms in 3 of 5 minutes."
  }

  assert {
    condition = alltrue([for route in ["bond", "bonds", "facets", "position", "volumes"] : (
      aws_cloudwatch_metric_alarm.screener_5xx[route].alarm_name == "data-processing-service-screener-${route}-5xx" &&
      aws_cloudwatch_metric_alarm.screener_5xx[route].evaluation_periods == 5 &&
      aws_cloudwatch_metric_alarm.screener_5xx[route].datapoints_to_alarm == 5 &&
      aws_cloudwatch_metric_alarm.screener_5xx[route].comparison_operator == "GreaterThanThreshold" &&
      aws_cloudwatch_metric_alarm.screener_5xx[route].threshold == 1 &&
      aws_cloudwatch_metric_alarm.screener_5xx[route].treat_missing_data == "notBreaching" &&
      one([for q in aws_cloudwatch_metric_alarm.screener_5xx[route].metric_query : q.expression if q.return_data]) == "100 * FILL(errors, 0) / requests" &&
      alltrue([for q in aws_cloudwatch_metric_alarm.screener_5xx[route].metric_query : q.id == "share" || (
        one(q.metric).namespace == "BondPlatform/DataProcessing" && one(q.metric).metric_name == "ScreenerRequest" &&
        one(q.metric).stat == "Sum" && one(q.metric).period == 60 && !q.return_data &&
        one(q.metric).dimensions == (q.id == "errors" ? tomap({ Route = route, Outcome = "SERVER_ERROR" }) : tomap({ Route = route }))
      )]) &&
      toset([for q in aws_cloudwatch_metric_alarm.screener_5xx[route].metric_query : q.id]) == toset(["errors", "requests", "share"])
    )])
    error_message = "Each route's 5xx alarm fires when server errors are over 1% of its requests for 5 consecutive minutes."
  }

  assert {
    condition = (
      aws_cloudwatch_metric_alarm.database_cpu_credits.alarm_name == "data-processing-service-database-cpu-credits" &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.namespace == "AWS/RDS" &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.metric_name == "CPUCreditBalance" &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.dimensions == tomap({ DBInstanceIdentifier = "data-processing-service" }) &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.period == 300 &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.evaluation_periods == 3 &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.datapoints_to_alarm == 3 &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.comparison_operator == "LessThanThreshold" &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.threshold == 50 &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.statistic == "Minimum" &&
      aws_cloudwatch_metric_alarm.database_cpu_credits.treat_missing_data == "notBreaching"
    )
    error_message = "The credit alarm fires when the database's minimum CPU credit balance is below 50 for 3 five-minute periods; missing data is not breaching."
  }

  assert {
    condition = alltrue([for alarm in concat(values(aws_cloudwatch_metric_alarm.screener_latency), values(aws_cloudwatch_metric_alarm.screener_5xx), [aws_cloudwatch_metric_alarm.database_cpu_credits]) :
      alarm.alarm_actions == toset([aws_sns_topic.alarms.arn]) && alarm.ok_actions == toset([aws_sns_topic.alarms.arn]) && strcontains(alarm.alarm_description, "Runbook: LLD section 20.10")
    ])
    error_message = "The screener alarms notify the existing topic and point at their runbook."
  }
}

run "outputs_match_what_the_fetch_service_checks" {
  command = plan

  assert {
    condition     = output.processor_api_endpoint == "https://processing.kagent.app/v1/event-ingestions"
    error_message = "The fetch service requires exactly this endpoint."
  }

  assert {
    condition     = can(regex("^arn:aws:execute-api:ap-south-1:[0-9]{12}:[^/]+/[^/]+/POST/v1/event-ingestions$", output.processor_submission_route_arn))
    error_message = "The route ARN must match the fetch service's precondition."
  }

  assert {
    condition     = output.vpc_id == "vpc-0123456789abcdef0" && output.source_reader_role_arns == ["arn:aws:iam::123456789012:role/data-processing-service-worker"]
    error_message = "The fetch service reads the VPC and grants artifact reads to the worker only."
  }
}

run "refuses_a_short_commit" {
  command = plan

  variables {
    deployment_commit = "0123456"
  }

  expect_failures = [var.deployment_commit]
}

run "refuses_a_source_prefix_that_widens_reads" {
  command = plan

  variables {
    source_key_prefix = ""
  }

  expect_failures = [var.source_key_prefix]
}
