# Alarms from LLD sections 20.10, 23.6 and 23.8, all notifying one topic.

resource "aws_sns_topic" "alarms" {
  name = "${local.name}-alarms"
}

resource "aws_sns_topic_subscription" "email" {
  count     = var.alert_email == null ? 0 : 1
  topic_arn = aws_sns_topic.alarms.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

locals {
  metric_namespace = "BondPlatform/DataProcessing"
}

# Every function but source-reprocess: its run is manual and watched through the workflow, which
# fails on a failed invocation, so no alarm is added for it (LLD section 25.6).
resource "aws_cloudwatch_metric_alarm" "function_errors" {
  for_each            = { for name, function in local.functions : name => function if name != "source-reprocess" }
  alarm_name          = "${local.name}-${each.key}-errors"
  alarm_description   = "The ${each.key} function failed an invocation."
  namespace           = "AWS/Lambda"
  metric_name         = "Errors"
  dimensions          = { FunctionName = aws_lambda_function.function[each.key].function_name }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "dead_letters" {
  alarm_name          = "${local.name}-dead-letters"
  alarm_description   = "A processing message reached the dead-letter queue."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = aws_sqs_queue.processing_dlq.name }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "failed_jobs" {
  alarm_name          = "${local.name}-failed-jobs"
  alarm_description   = "A processing job ended FAILED."
  namespace           = local.metric_namespace
  metric_name         = "JobOutcome"
  dimensions          = { Outcome = "FAILED" }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
}

# Any bond whose yield calculation threw (LLD section 24.9, decision 0020). The publication itself
# succeeded; the record holds CALCULATION_ERROR. The runbook is in LLD section 24.9.
resource "aws_cloudwatch_metric_alarm" "yield_calculation_errors" {
  alarm_name          = "${local.name}-yield-calculation-errors"
  alarm_description   = "A bond yield could not be calculated; the publication itself succeeded. See LLD section 24.9, runbook."
  namespace           = local.metric_namespace
  metric_name         = "YieldComputation"
  dimensions          = { Outcome = "CALCULATION_ERROR" }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "stuck_jobs" {
  alarm_name          = "${local.name}-stuck-jobs"
  alarm_description   = "The sweeper failed a job that made no progress."
  namespace           = local.metric_namespace
  metric_name         = "StuckJobsFailed"
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
}

# The sweeper records this once a day after its sweep, so a day without data means it did not run.
# A daily alarm is evaluated about hourly, so it reports up to an hour late, and it starts in
# alarm after a first deploy until the first 22:00 run.
resource "aws_cloudwatch_metric_alarm" "outbox_backlog" {
  alarm_name          = "${local.name}-outbox-backlog"
  alarm_description   = "The daily sweep left an event pending over ten minutes, or the sweeper did not report."
  namespace           = local.metric_namespace
  metric_name         = "OldestPendingOutboxAge"
  statistic           = "Maximum"
  period              = 86400
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 600
  treat_missing_data  = "breaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "api_5xx" {
  alarm_name          = "${local.name}-api-5xx"
  alarm_description   = "The API returned server errors."
  namespace           = "AWS/ApiGateway"
  metric_name         = "5xx"
  dimensions          = { ApiId = aws_apigatewayv2_api.http.id, Stage = "$default" }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  comparison_operator = "GreaterThanThreshold"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}

# The screener's alarms, two per route and one on CPU credits (LLD section 20.10, which holds their runbook). They notify the same
# topic, which has no subscriber while alert_email is unset: an accepted risk for the pilot. Decision 0025 adds the position
# route's two.
locals {
  screener_route_names = toset(["bond", "bonds", "facets", "position", "volumes"])
}

# Requests that loaded the copy (Refreshed=true) are left out: the latency target covers requests
# served from the copy.
resource "aws_cloudwatch_metric_alarm" "screener_latency" {
  for_each            = local.screener_route_names
  alarm_name          = "${local.name}-screener-${each.key}-latency"
  alarm_description   = "Screener ${each.key} requests served from the copy took over 300 ms at p95. Runbook: LLD section 20.10, Alarms."
  namespace           = local.metric_namespace
  metric_name         = "ScreenerLatency"
  dimensions          = { Route = each.key, Refreshed = "false" }
  extended_statistic  = "p95"
  period              = 60
  evaluation_periods  = 5
  datapoints_to_alarm = 3
  comparison_operator = "GreaterThanThreshold"
  threshold           = 300
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "screener_5xx" {
  for_each            = local.screener_route_names
  alarm_name          = "${local.name}-screener-${each.key}-5xx"
  alarm_description   = "Over 1% of screener ${each.key} requests were server errors. Runbook: LLD section 20.10, Alarms."
  evaluation_periods  = 5
  datapoints_to_alarm = 5
  comparison_operator = "GreaterThanThreshold"
  threshold           = 1
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]

  # PutMetricAlarm takes the one query that returns data as the alarm's value; the others must say
  # false, since an unset ReturnData means true.
  metric_query {
    id          = "share"
    expression  = "100 * FILL(errors, 0) / requests"
    label       = "Server error percentage"
    return_data = true
  }

  metric_query {
    id          = "errors"
    return_data = false
    metric {
      namespace   = local.metric_namespace
      metric_name = "ScreenerRequest"
      dimensions  = { Route = each.key, Outcome = "SERVER_ERROR" }
      stat        = "Sum"
      period      = 60
    }
  }

  metric_query {
    id          = "requests"
    return_data = false
    metric {
      namespace   = local.metric_namespace
      metric_name = "ScreenerRequest"
      dimensions  = { Route = each.key }
      stat        = "Sum"
      period      = 60
    }
  }
}

# Whether the instance runs in standard or unlimited credit mode is not recorded (LLD section 20.10).
resource "aws_cloudwatch_metric_alarm" "database_cpu_credits" {
  alarm_name          = "${local.name}-database-cpu-credits"
  alarm_description   = "The database's CPU credit balance stayed below 50 for 15 minutes. Runbook: LLD section 20.10, Alarms."
  namespace           = "AWS/RDS"
  metric_name         = "CPUCreditBalance"
  dimensions          = { DBInstanceIdentifier = local.persistent.database_identifier }
  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 3
  datapoints_to_alarm = 3
  comparison_operator = "LessThanThreshold"
  threshold           = 50
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alarms.arn]
  ok_actions          = [aws_sns_topic.alarms.arn]
}
