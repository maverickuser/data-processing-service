variable "aws_region" {
  type    = string
  default = "ap-south-1"
}

variable "hosted_zone_id" {
  type        = string
  description = "The existing public kagent.app zone; this root manages only the processing.kagent.app records."
}

variable "deployment_commit" {
  type        = string
  description = "The commit whose package is deployed, read from releases/{commit}/ in the package bucket."
  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.deployment_commit))
    error_message = "deployment_commit must be a full lowercase 40-character commit SHA."
  }
}

variable "package_sha256" {
  type        = string
  description = "Base64-encoded SHA-256 of the package, so a changed object is never deployed silently."
  validation {
    condition     = can(regex("^[A-Za-z0-9+/]{43}=$", var.package_sha256))
    error_message = "package_sha256 must be a base64-encoded SHA-256 digest."
  }
}

variable "package_bucket" {
  type    = string
  default = "data-processing-service-artifacts"
}

variable "enable_live_triggers" {
  type        = bool
  default     = true
  description = "Enable API routes, queue consumption, and schedule targets only after a successful migration and alias promotion."
}

# LLD section 23.6: the deploy that introduces the screener creates its routes and warm-up only
# after the read alias points at a version with ReadApiHandler, so the old version never gets them.
variable "enable_screener_triggers" {
  type        = bool
  default     = true
  description = "Create the two screener routes and the warm-up target and permission; off in the first apply of the deploy that introduces them."
}

variable "persistent_state_bucket" {
  type    = string
  default = "data-processing-service-terraform-state"
}

variable "persistent_state_key" {
  type    = string
  default = "persistent/terraform.tfstate"
}

# Owned by data-fetch-service. Plain values, not its remote state, so this service can be applied
# before the fetch service, which reads this root's outputs.
variable "source_bucket" {
  type        = string
  default     = "data-fetch-service-artifacts"
  description = "The fetch service's artifact bucket, the only bucket the worker reads."
}

variable "source_key_prefix" {
  type        = string
  default     = "runs/"
  description = "The only key prefix the worker may read in the source bucket."
  validation {
    condition     = can(regex("^[a-z0-9-]+/$", var.source_key_prefix))
    error_message = "source_key_prefix must be one non-empty path segment ending in a slash."
  }
}

variable "security_details_queue_name" {
  type        = string
  default     = "data-fetch-service-ingress"
  description = "The fetch service's queue for security-details events, in this account and region."
}

variable "event_source" {
  type    = string
  default = "urn:bond-platform:structured-file-processing:prod"
}

variable "alert_email" {
  type        = string
  default     = null
  description = "Recipient of alarm notifications; none is subscribed until it is set."
}

# LLD section 23.1. Reserved concurrency needs the account's unreserved concurrency to stay at
# least 100 after these are subtracted.
variable "reserved_concurrency" {
  type = object({
    read_api       = number
    submission_api = number
  })
  default = { read_api = 10, submission_api = 5 }
}

variable "read_throttle" {
  type        = object({ rate_limit = number, burst_limit = number })
  default     = { rate_limit = 20, burst_limit = 40 }
  description = "API Gateway throttling for the public read routes, per second."
}

variable "screener_throttle" {
  type        = object({ rate_limit = number, burst_limit = number })
  default     = { rate_limit = 10, burst_limit = 20 }
  description = "API Gateway throttling of each screener route, per second (LLD section 20.10)."
}

variable "submission_throttle" {
  type    = object({ rate_limit = number, burst_limit = number })
  default = { rate_limit = 5, burst_limit = 10 }
}
