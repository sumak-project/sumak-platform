# PROD infrastructure (sprint task T3, academic simulation)

Account `369879349549` (`sumak-prod-core`), `us-east-1`, 2026-11-30, commit
`b044b87`. **Result: the entry ALB is applied and the PROD node group is
`ACTIVE` with 3 of 3 nodes `InService` (07:48Z).** Apply and the provisional certificate were authorized by the
user. No service, Helm release or image was deployed. No data, key, certificate
or secret was copied between environments. This replaces the earlier `BLOCKED`
attempt (expired lab session).

## Existing roots

`terraform plan -detailed-exitcode` under
`infra/accounts/sumak-prod-core/us-east-1/prod` returned 0 (no changes) for
state-backend, network, network-boundaries, ecr, ecr-platform, bastion, eks,
admin-access and postgresql. Nothing was applied in them. `bastion` was planned
with both `existing_running_*` precondition inputs set to 0; `eks` and
`postgresql` used the earlier inputs in `~/.cache/sumak-prod-tf/`.

## Entry ALB (`alb` root)

Saved create-only plan applied: 26 added, 0 changed, 0 destroyed. The following
plan returned no changes.

| Check (read-only) | Observed |
| --- | --- |
| ALB | `sumak-prod`, active, internet-facing, deletion protection on, access logs off |
| DNS name | `sumak-prod-746257558.us-east-1.elb.amazonaws.com` |
| WAF | `sumak-prod-entry` associated: default allow, two rate limits, Common and KnownBadInputs managed rules |
| Listener | HTTPS 443, `ELBSecurityPolicy-TLS13-1-2-2021-06`, mutual TLS off |
| Certificate | **Provisional self-signed**, imported into ACM, `CN=prod.sumak.test`, expires 2027-02-28; new PROD key in `~/.sumak/tls/prod/` |
| Security groups | `sg-06cece48ddf75faf2` ingress 443 from 15 Cloudflare ranges and one operator `/32`; egress 30445 to the cluster security group, which admits 30445 from it |
| Targets | Target group attached to the node group; at apply time none registered (zero nodes then) |
| Request from the operator address (certificate not verified) | HTTP 503 |

The operator address equals the one in the DEV and QA tfvars (neither was
re-applied). `prod.sumak.test` is not a public DNS record.

## Node launch failure (recovered)

From about 06:45Z to 07:15Z `sumak-prod-general` was `DEGRADED`
(`AsgInstanceLaunchFailures`, `Client.InternalError` on launch). CloudTrail
showed `RunInstances` and KMS calls succeeding, and the launch template matched
QA in AMI, disk and encryption settings. **Cause not determined.**

| Step (07:30Z to 07:48Z) | Observed |
| --- | --- |
| Two temporary `t3.large` instances outside the node group (one with the EKS AMI and an encrypted disk, one with plain AL2023 unencrypted) | Both reached `running`; both terminated |
| Suspend and resume of the ASG `Launch` process, 9 minutes | No new launch |
| Node group scaled to min/desired 0, then back to min 3, max 3, desired 3 | Three instances launched at 07:45:49Z, one per zone, all `InService`; group `ACTIVE`, no health issues |
| `terraform plan -detailed-exitcode` of the `eks` root afterwards | 0, no changes |

If it recurs, repeat the scale to 0 and back. ALB targets are `unhealthy`
(`FailedHealthChecks`), expected while no api-gateway is deployed.

Also observed: RDS `rds-core-prod` available, bastion running.

## NOT_RUN

Trusted (instructor-signed or Cloudflare Origin CA) certificate, DNS, Cloudflare,
WAF blocking behavior, access from other source addresses, healthy targets,
api-gateway and service deployment, `kubectl` checks, load, rollback.

## Recurring cost

Running: EKS control plane, RDS `db.t3.medium`, one `t3.small` bastion,
interface VPC endpoints (`ec2`, `ecr.api`, `ecr.dkr`, `ssm`, `ssmmessages`,
`ec2messages`), Secrets Manager secrets, 3 x `t3.large` nodes,
and unattached Elastic IP `3.214.205.146` (not needed by the ALB design). Added
today: ALB, its public IPv4 addresses and the web ACL; estimate from public list
prices about USD 25 per month before public IPv4, capacity units and requests
(not observed billing).
