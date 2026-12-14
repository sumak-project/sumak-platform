# SCRUM-126 QA and DEV isolation verification

Read-only checks on 2026-11-29, 21:46Z-21:55Z. Executed after the QA
deployment (SCRUM-162), not before it as the ticket order requires. No AWS or
Kubernetes resource was changed by these checks (the separate SCRUM-121
rehearsal changed Helm revisions in QA). No secret value was read or printed;
Kubernetes and AWS secrets were listed by name and key name only. PROD not
accessed.

## Result: PARTIAL

## Identity

| Profile | STS account | `infra/accounts-map.yaml` |
| --- | --- | --- |
| sumak-qa | `043043557437` | match |
| sumak-dev | `632080579751` | match on masked suffix `9751` |
| sumak-dev-integration | `772355916718` | match |

All three sessions are `voclabs` assumed roles with the same lab user name:
accounts are separate, the human operator principal is not.

## Checks

| Control | Status | Observed |
| --- | --- | --- |
| Terraform state | PASS | One bucket per account; public access fully blocked, AES256, versioning on, policy denies insecure transport. QA bucket holds only `us-east-1/qa/*` keys, DEV only `us-east-1/dev/*`. State contents not inspected. |
| QA sources free of DEV references | PASS | No DEV account IDs, `sumak-dev`, `10.10.` or `rds-core-dev` in `infra/accounts/sumak-qa`, `config/qa`, `infra/k8s/qa`. `scripts/qa` names the DEV integration account `772355916718` in the optional notification guard (see gaps). Remote state references are between QA roots. |
| Cross-account denial | PASS (sampled) | AccessDenied: DEV and DEV-integration listing QA state; QA listing DEV and DEV-integration state; DEV/QA `DescribeSecret` on each other's identity runtime secret; DEV/QA ECR `DescribeImages` on each other's identity repository; QA `GetParameters` on a DEV n8n parameter name. |
| Resource sharing policies | PASS | No secret resource policy, ECR repository or registry policy, or ECR replication rule in DEV or QA. |
| AWS RAM shares | BLOCKED | `ram:GetResourceShares` denied by the lab role in all three accounts. |
| Secrets | PASS (names and provenance) | Separate `rds-core-qa/*` and `rds-core-dev/*` secrets plus RDS-managed master secrets, distinct creation times and version IDs. The bootstrap scripts generate passwords with `openssl rand` per environment. Values were not compared. No QA SSM parameters. |
| Database | PASS (infrastructure) | Distinct RDS instances and endpoints, private, encrypted; 5432 ingress only from two security groups of the own account; no manual or shared snapshot seen (one automated each). Table contents not inspected. |
| Network | PASS | QA VPC `10.20.0.0/16`: no peering, no transit gateway attachment, only own CIDR in security group ingress, no foreign group references. DEV VPC `10.10.0.0/16` peers only with DEV-integration. EKS APIs private only; bastions without public IP. |
| Kubernetes configuration | PASS | QA service ConfigMaps point to the QA RDS endpoint and in-namespace Kafka, Keycloak and identity-svc; DEV ones to DEV. QA has no notification webhook keys. `aws-auth` maps only the own node role in each cluster. |
| Cluster access entries | BLOCKED | Authentication mode does not support `ListAccessEntries`; implicit creator access not enumerated. |
| Artifact identity | PASS | identity-svc `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408` and config-svc `sha256:b2076a736a003f46b0e1a555b24a3825586d51fe8b6fc310fb49e0043e1f898e`: same in DEV running, QA running, both ECR repositories (tag `git-f2e48e1...`) and DEV promotion evidence. Kafka and Keycloak running digests also equal. |
| CI credentials | PASS (names) | Repository secrets are only `SUMAK_DEV_AWS_*`; no QA credential stored in GitHub; environments hold no secrets or variables. |
| QA approval | PASS | Run `46297484592`: `qa-promotion-approval` approved by `ldalomoto`. PR #105 merged to `qa` at `f2e48e1`; it has no GitHub PR review. |

## Gaps and pending items

- `scripts/qa/deploy_qa_service.sh` expects DEV-integration account
  `772355916718` for QA notification secrets. Enabling it as written would
  make QA depend on that account; QA n8n is `NOT_RUN` and needs a decision.
- No Kubernetes NetworkPolicy in either application namespace.
- Remote `qa` branch is not protected.
- Evidence access: the repository is public, so committed evidence (including
  account IDs and endpoints) is world-readable. Needs reviewer acceptance.
- Same lab user operates every account; no separation of duties evidenced.
- Secret values, database contents, state contents and full IAM policies were
  not compared; RAM and access entries are blocked as above.
- Pending approvals: reviewer acceptance of this record; PROD promotion
  (`JuanGuevara90`) not requested. SCRUM-157 and SCRUM-120 not verified closed.
- Documentation impact: operational evidence only; no behavior or controls
  changed.
