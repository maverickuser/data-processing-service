mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::123456789012:role/bondplatform-log-forwarder" }
  }
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:ap-south-1:123456789012:function:bondplatform-log-forwarder" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:ap-south-1:123456789012:log-group:/aws/lambda/bondplatform-log-forwarder" }
  }
}

mock_provider "aws" {
  alias = "us_east_1"
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:us-east-1:123456789012:function:bondplatform-log-forwarder" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-1:123456789012:log-group:/aws/lambda/bondplatform-log-forwarder" }
  }
}

run "subscribes_every_listed_group_and_never_itself" {
  assert {
    condition     = length(aws_cloudwatch_log_subscription_filter.forwarded) == length(var.log_groups)
    error_message = "One subscription per listed log group."
  }
  assert {
    condition     = !contains(keys(var.log_groups), aws_cloudwatch_log_group.forwarder.name)
    error_message = "The forwarder's own log group must not be forwarded: it would loop."
  }
  assert {
    condition     = length(aws_cloudwatch_log_subscription_filter.forwarded_us_east_1) == length(var.us_east_1_log_groups)
    error_message = "One subscription per listed us-east-1 log group."
  }
}
