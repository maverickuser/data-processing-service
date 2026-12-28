variable "aws_region" {
  type    = string
  default = "ap-south-1"
}

variable "api_key_parameter" {
  description = "SSM SecureString holding the HyperDX ingestion key. Created by hand, never by Terraform."
  type        = string
  default     = "/bondplatform/hyperdx/ingestion-key"
}

variable "endpoint" {
  type    = string
  default = "https://in-otel.hyperdx.io/v1/logs"
}

variable "log_groups" {
  description = "Existing log group name to the service.name shown in HyperDX."
  type        = map(string)
  default = {
    "/aws/apigateway/data-processing-service"              = "bondplatform-processing"
    "/aws/lambda/data-processing-service-migration"        = "bondplatform-processing"
    "/aws/lambda/data-processing-service-outbox-sweeper"   = "bondplatform-processing"
    "/aws/lambda/data-processing-service-read-api"         = "bondplatform-processing"
    "/aws/lambda/data-processing-service-retention"        = "bondplatform-processing"
    "/aws/lambda/data-processing-service-source-reprocess" = "bondplatform-processing"
    "/aws/lambda/data-processing-service-submission-api"   = "bondplatform-processing"
    "/aws/lambda/data-processing-service-worker"           = "bondplatform-processing"
    "/aws/lambda/data-processing-service-yield-recompute"  = "bondplatform-processing"
    "/aws/rds/instance/data-processing-service/postgresql" = "bondplatform-processing"
    "/aws/apigateway/data-fetch-service"                   = "bondplatform-fetch"
    "/aws/lambda/data-fetch-service-admission"             = "bondplatform-fetch"
    "/aws/lambda/data-fetch-service-api"                   = "bondplatform-fetch"
    "/aws/lambda/data-fetch-service-delivery"              = "bondplatform-fetch"
    "/aws/lambda/data-fetch-service-pull"                  = "bondplatform-fetch"
    "/aws/lambda/data-fetch-service-reconciler"            = "bondplatform-fetch"
  }
}

variable "us_east_1_log_groups" {
  description = "As log_groups, for groups in us-east-1."
  type        = map(string)
  default = {
    "bond-screener-web-access" = "bondplatform-web"
  }
}
