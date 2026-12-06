# EventBridge rules send the scheduled-event shape the handlers read. Each function's resource
# policy admits only its own rule, on the live alias.

locals {
  schedules = {
    # 22:00 in India. A failed sweep would otherwise wait a day, so Lambda retries it; a repeated
    # sweep is safe, as FIFO deduplication uses the outbox event ID.
    outbox-sweeper = { expression = "cron(30 16 * * ? *)", retries = 2, function_retries = 2 }
    # Sundays at 03:00 in India.
    retention = { expression = "cron(30 21 ? * SAT *)", retries = 2, function_retries = 0 }
  }
}

resource "aws_cloudwatch_event_rule" "schedule" {
  for_each            = local.schedules
  name                = "${local.name}-${each.key}"
  schedule_expression = each.value.expression
}

resource "aws_cloudwatch_event_target" "schedule" {
  for_each = var.enable_live_triggers ? local.schedules : {}
  rule     = aws_cloudwatch_event_rule.schedule[each.key].name
  arn      = aws_lambda_alias.live[each.key].arn

  retry_policy {
    maximum_retry_attempts       = each.value.retries
    maximum_event_age_in_seconds = 3600
  }
}

# `retries` covers EventBridge failing to invoke the function; `function_retries` covers the
# function itself failing, which Lambda retries asynchronously.
resource "aws_lambda_function_event_invoke_config" "schedule" {
  for_each                     = local.schedules
  function_name                = aws_lambda_function.function[each.key].function_name
  qualifier                    = aws_lambda_alias.live[each.key].name
  maximum_retry_attempts       = each.value.function_retries
  maximum_event_age_in_seconds = 3600
}

resource "aws_lambda_permission" "schedule" {
  for_each      = var.enable_live_triggers ? local.schedules : {}
  statement_id  = "AllowScheduleInvoke"
  action        = "lambda:InvokeFunction"
  principal     = "events.amazonaws.com"
  function_name = aws_lambda_function.function[each.key].function_name
  qualifier     = aws_lambda_alias.live[each.key].name
  source_arn    = aws_cloudwatch_event_rule.schedule[each.key].arn
}

# The screener warm-up (LLD section 20.10): every 5 minutes, ReadApiHandler reloads the read
# function's copy when it is older than 55 minutes. A missed warm-up is not retried, since the next
# one comes 5 minutes later. The target and permission exist only once the live alias runs
# ReadApiHandler (enable_screener_triggers, LLD section 23.6); the old handler would fail the event.
resource "aws_cloudwatch_event_rule" "screener_warm_up" {
  name                = "${local.name}-screener-warm-up"
  schedule_expression = "rate(5 minutes)"
}

resource "aws_cloudwatch_event_target" "screener_warm_up" {
  count = local.screener_triggers ? 1 : 0
  rule  = aws_cloudwatch_event_rule.screener_warm_up.name
  arn   = aws_lambda_alias.live["read-api"].arn
  input = jsonencode({ screenerWarmUp = true })

  retry_policy {
    maximum_retry_attempts       = 0
    maximum_event_age_in_seconds = 300
  }
}

resource "aws_lambda_function_event_invoke_config" "screener_warm_up" {
  function_name                = aws_lambda_function.function["read-api"].function_name
  qualifier                    = aws_lambda_alias.live["read-api"].name
  maximum_retry_attempts       = 0
  maximum_event_age_in_seconds = 300
}

resource "aws_lambda_permission" "screener_warm_up" {
  count         = local.screener_triggers ? 1 : 0
  statement_id  = "AllowScreenerWarmUpInvoke"
  action        = "lambda:InvokeFunction"
  principal     = "events.amazonaws.com"
  function_name = aws_lambda_function.function["read-api"].function_name
  qualifier     = aws_lambda_alias.live["read-api"].name
  source_arn    = aws_cloudwatch_event_rule.screener_warm_up.arn
}
