# The screener origin secret (LLD section 20.10, decision 0011). The webapp's CloudFront
# distribution sends it as X-Screener-Origin-Secret, and the read function accepts every current
# generation, so a rotation adds a generation, redeploys the webapp, then removes the old one.
# The values live only in this root's state, the SSM parameter, and the read function's
# environment; the read function makes no SSM call.

variable "screener_origin_secret_generations" {
  type        = list(string)
  default     = ["1"]
  description = "One secret per entry, oldest first; the last is the newest. Changed only by the rotation runbook in LLD section 20.10."
  validation {
    condition = (
      length(var.screener_origin_secret_generations) >= 1 &&
      length(var.screener_origin_secret_generations) <= 2 &&
      length(distinct(var.screener_origin_secret_generations)) == length(var.screener_origin_secret_generations)
    )
    error_message = "screener_origin_secret_generations must hold one or two distinct generations."
  }
}

resource "random_password" "screener_origin_secret" {
  for_each = toset(var.screener_origin_secret_generations)
  length   = 48
  upper    = true
  lower    = true
  numeric  = true
  special  = false
}

locals {
  screener_origin_secrets = [for generation in var.screener_origin_secret_generations : random_password.screener_origin_secret[generation].result]
}

# The webapp's Terraform reads this to configure CloudFront. The AWS-managed aws/ssm key encrypts it.
resource "aws_ssm_parameter" "screener_origin_secret" {
  name        = "/data-processing-service/screener-origin-secret"
  description = "Newest screener origin secret, sent by the bond-screener-web CloudFront distribution"
  type        = "SecureString"
  tier        = "Standard"
  value       = local.screener_origin_secrets[length(local.screener_origin_secrets) - 1]
}
