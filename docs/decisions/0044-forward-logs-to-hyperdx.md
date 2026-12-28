# 0044 — Forward logs to HyperDX

Date: 2026-12-28
Status: proposed (owner request of 2026-12-28: search all logs in HyperDX, by application name).

## Context

Logs of the processing and fetch services are in CloudWatch, one group per function. The owner wants them searchable in hosted HyperDX, on its free plan (3 GB a month, kept 3 days, one user). The 30 days to 2026-12-28 held about 160 MB.

## Decision

- A separate Terraform root, `infra/log-forwarding`, subscribes one Lambda function to the listed log groups of both services. Neither service's code changes.
- The function posts OTLP/HTTP JSON to `https://in-otel.hyperdx.io/v1/logs`. `service.name` is `bondplatform-processing` or `bondplatform-fetch`.
- Every IPv4 address is cut to /24 and every IPv6 address to /48 before it leaves AWS.
- The ingestion key is an SSM `SecureString` created by hand; Terraform holds only its name.
- The function is this repository's own rather than HyperDX's published shipper, so that addresses can be shortened.
- CloudWatch stays, with 30 days' retention: HyperDX keeps only 3.

## Consequences

- Log content, the database's included, is now held by a third party.
- A batch HyperDX refuses is retried twice by Lambda, then dropped from HyperDX only; CloudWatch keeps it. Nothing alarms on this yet.
- A new log group is forwarded only when added to `log_groups`. A listed group that does not exist fails the deployment, so removing a service's log groups needs the list changed first.
- Website access logs are the `bond-screener-web-access` group in us-east-1 (CloudWatch does not deliver across regions), `service.name` `bondplatform-web`, read by a second copy of the function there, which takes the key from ap-south-1; `bond-screener-web` creates it, without viewer addresses (its decision 0044).
