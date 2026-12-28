# Infrastructure

Terraform for the production environment in `ap-south-1`, pinned to Terraform `~> 1.16.4`, AWS provider `6.61.0`, and (in `persistent/` only) random provider `3.9.1`, with committed lock files. Nothing here has been applied; see [implementation status](../docs/plans/implementation-status.md).

| Directory | Owns |
|---|---|
| `bootstrap/` | The Lambda package bucket `data-processing-service-artifacts` |
| `persistent/` | RDS PostgreSQL 16, its subnet group, parameter group, security group, and log group; the canonical-file bucket `data-processing-service-canonical`; the screener origin secret and its SSM parameter. The database and bucket are `prevent_destroy` and outlive every application deployment |
| `application/` | The six Lambda functions and their IAM roles, the HTTP API at `processing.kagent.app`, the FIFO processing queue and its DLQ, schedules, alarms, and DNS. Disposable: destroying it keeps every byte of data |
| `log-forwarding/` | The `bondplatform-log-forwarder` function and its subscriptions on the processing and fetch services' log groups, which it does not own (decision 0044). Needs the hand-made SSM `SecureString` `/bondplatform/hyperdx/ingestion-key`. Not yet in the deploy workflow, so nothing creates it |
| `modules/network/` | Nothing: a read-only view of the shared network state for this service |

The network (VPC, subnets, NAT gateway, endpoints, Lambda security groups) is owned by [cloud-platform-network](https://github.com/maverickuser/cloud-platform-network). Never define network resources here.

## State

The deploy workflow creates the state bucket `data-processing-service-terraform-state` (versioned, encrypted, no public access) before any Terraform runs, because a root cannot keep its state in a bucket it creates. State is locked with an S3 lock file. Each root has its own key, `<root>/terraform.tfstate` (`bootstrap`, `persistent`, `application`):

```sh
terraform -chdir=infra/bootstrap init \
  -backend-config=bucket=data-processing-service-terraform-state \
  -backend-config=key=bootstrap/terraform.tfstate \
  -backend-config=region=ap-south-1 \
  -backend-config=use_lockfile=true
```

## Persistent resources

The database is `db.t4g.micro`, 20 GB gp3, single zone, encrypted, not publicly accessible, with seven days of backups, deletion protection, and a final snapshot. `rds.force_ssl` refuses connections without TLS, and the server certificate comes from `rds-ca-rsa2048-g1`, which the packaged `ap-south-1` bundle covers. IAM database authentication is on; the master password is generated and kept by RDS in Secrets Manager, so this repository creates and rotates no database secret. Its security group admits PostgreSQL only from the network's `processing` Lambda security group and has no egress.

The screener origin secret (LLD section 20.10, decision 0011) is one `random_password` of 48 letters and digits per entry of `screener_origin_secret_generations` (default `["1"]`; one or two distinct entries, oldest first). The last entry, the newest, is stored in the SSM `SecureString` parameter `/data-processing-service/screener-origin-secret` (AWS-managed `aws/ssm` key), which the webapp's Terraform reads for CloudFront. Rotation follows the runbook in LLD section 20.10: append a generation and merge, redeploy the webapp, then remove the old generation and merge. The values are kept only in this root's state, the parameter, and the read function's environment; plans and applies show them only as `(sensitive value)`. `terraform_remote_state` drops the output's sensitive mark and the Lambda schema does not mark environment variables, so `infra/application` applies `sensitive()` to `SCREENER_ORIGIN_SECRETS` again (asserted by I-ADM-07a). The deploy role needs the SSM permissions listed in the [implementation context](../docs/plans/implementation-context-spec.md).

Outputs read by the application root: `database_address`, `database_port`, `database_name`, `database_resource_id` (for `rds-db:connect` ARNs), `database_master_secret_arn` (the migration function's only), `database_security_group_id`, `canonical_bucket`, `canonical_bucket_arn`, `screener_origin_secrets` (sensitive; every accepted value, oldest first).

A destroy takes the final snapshot `data-processing-service-final`; delete or rename an older snapshot of that name first. Destroying it takes three deliberate steps: remove `prevent_destroy`, turn off deletion protection, then destroy. No workflow does this.

**Restored from a snapshot.** The first instance was deleted by hand on 2026-11-02, which left the manual snapshot `data-processing-service-final` (2026-11-02T18:08:33Z, Flyway history V1–V11). Since 2026-12-12 `snapshot_identifier` names that snapshot, so the deploy after a missing instance restores it rather than creating an empty database; the migration function then applies V12 onward. Keep the snapshot until the restored instance is available. `snapshot_identifier` is in `ignore_changes`: once the instance exists, renaming, deleting, or replacing the snapshot never replaces it. On a restore, AWS provider 6.61.0 sends no `username`, `storage_encrypted` or (for PostgreSQL) `db_name` and the instance takes them from the snapshot, which holds the same values; it passes the parameter group, subnet group, security group, IAM authentication and log exports to the restore, then sets `engine_version`, storage, backups, windows and `manage_master_user_password` with an immediate `ModifyDBInstance`. The restore never sends `ca_cert_identifier`, so the instance takes the CA RDS chooses; if that differs from `rds-ca-rsa2048-g1`, a later apply changes it in place, and the restoring deploy does not apply that change immediately. RDS creates a new master secret with a new ARN; the application root reads it from `database_master_secret_arn`, and the new `database_resource_id` likewise, so nothing holds the old values.

If the restore succeeds but the follow-up `ModifyDBInstance` fails or times out (a missing `rds:ModifyDBInstance`, `secretsmanager:CreateSecret` or `secretsmanager:TagResource` permission for the managed master password, a rejected engine version, or the deploy job's 90-minute limit), the provider has already recorded the instance, as tainted. The next deploy then plans a replacement, which `prevent_destroy` refuses, so rerunning `deploy.yml` alone cannot recover. Fix the cause, run `terraform -chdir=infra/persistent untaint aws_db_instance.database` against the production state (initialised with the same `-backend-config` values as the `Apply persistent storage` step of `deploy.yml`), then rerun `deploy.yml`, whose apply completes the settings in place.

Two consequences remain (tech debt): the restore snapshot has the final-snapshot name, so a destroy fails to write its final snapshot until that snapshot is deleted or renamed (the destroy stops; nothing is lost); and if the instance is ever missing again, the next deploy restores this 2026-11-02 snapshot, not a newer one, unless `restore_snapshot_identifier` is changed first.

## Application

Inputs: `hosted_zone_id`, `deployment_commit` (full SHA) and `package_sha256` (base64) of the package at `releases/{commit}/data-processing-service-lambda.zip` in the package bucket, and optionally `alert_email`. The fetch service's queue and bucket are plain inputs with their deployed names as defaults (`security_details_queue_name`, `source_bucket`, `source_key_prefix`), so this root applies before the fetch service. It reads the persistent state (`persistent/terraform.tfstate`) and the shared network.

| Function | Database role | AWS actions besides its logs and network interfaces |
|---|---|---|
| `read-api` | `processing_reader` | none (`SCREENER_ORIGIN_SECRETS` comes from the persistent output through its environment, comma-separated; no SSM call) |
| `submission-api` | `processing_submission` | `sqs:SendMessage` on the processing queue |
| `worker` | `processing_worker` | consume the processing queue; `sqs:SendMessage` on the security-details queue; `s3:GetObject`/`GetObjectVersion` on the fetch bucket's `runs/*`; `s3:PutObject` on the canonical bucket's `canonical/*` |
| `outbox-sweeper` | `processing_sweeper` | `sqs:SendMessage` on both queues |
| `retention` | `processing_retention` | none |
| `migration` | master user, from the secret | `secretsmanager:GetSecretValue` on the master secret only |

Every function role may `rds-db:connect` only as its own database role, except the migration role, which has no `rds-db:connect`. Terraform publishes a version on each change and creates the `live` alias once; the deploy workflow invokes the migration function's new version, then moves each alias to `published_versions`.

The deploy workflow runs the exact-commit CI gates, checks the configured AWS role and hosted zone, applies the versioned shared network, and refuses to invoke Flyway unless that network has an available Secrets Manager interface endpoint with private DNS (a NAT gateway in the network only raises a warning). It creates the state bucket when absent, applies `bootstrap` then `persistent`, and uploads the package at `releases/{commit}/data-processing-service-lambda.zip` with a SHA-256 checksum. It checks application state before the first application apply. If no traffic trigger exists yet, it applies with `enable_live_triggers=false`: no API routes, worker event source mapping, or schedule targets exist. If traffic triggers already exist, it preserves them so the old live aliases keep serving during migration. After Flyway succeeds and the live aliases move, a second apply with `enable_live_triggers=true` activates or restores all triggers. A failed first migration leaves traffic disabled until deployment succeeds on retry. Aliases move one function at a time; if a move fails partway, the run stops before activation and a rerun moves the rest. `destroy-application.yml` requires a typed confirmation and plans destruction in `infra/application` only.

The processing queue's policy refuses `SendMessage` from every principal except the submission and sweeper roles, administrators included, so moving messages back from the dead-letter queue (`StartMessageMoveTask`) or a manual test send needs a temporary policy change.

On the first release, API routes are unavailable during migration, queue messages wait in SQS, and scheduled rules have no targets. Later releases preserve live traffic through the old aliases during migration. If first-release activation fails, rerun the deployment to finish it.

The reserved concurrency (read 10, submission 5, sweeper, retention, and migration 1 each) needs the account's Lambda concurrency quota to be at least 118, because AWS keeps 100 unreserved.

Outputs for the fetch service: `vpc_id`, `processor_api_endpoint`, `processor_submission_route_arn`, `source_reader_role_arns` (its `processor_reader_role_arns`), `security_details_sender_role_arns` (add to its `external_producer_role_arns`). For the deploy workflow: `function_names`, `published_versions`, `alias_name`, `file_processing_queue_url`.

## Shared network module

`modules/network` reads `cloud-platform-network-terraform-state` / `network/terraform.tfstate` and outputs `vpc_id`, `vpc_cidr`, `private_subnet_ids` (in zone order), and `lambda_security_group_id` (the `processing` entry). The plan fails when there are fewer than two private subnets, when the network has no `processing` Lambda security group, or when a subnet or the group is outside the shared VPC or a subnet assigns public addresses.

## Local checks

`make check-infra TERRAFORM=/path/to/terraform` runs `fmt -check`, then `init -backend=false`, `validate`, and the mocked `terraform test` suite in every directory. It downloads the provider but needs no AWS credentials. CI runs it as stage 7.
