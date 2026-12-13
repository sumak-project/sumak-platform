# PROD environment operator runbook (SCRUM-295)

This runbook covers only the synthetic PROD environment in its own AWS account
(`sumak-prod-core`, `us-east-1`). PROD infrastructure must be explicitly
approved, and promotion gates/reviewer approval remain mandatory. This is not
an instruction to bypass the `dev` -> `qa` -> `prod` promotion path. Never use
real personal data.

## PROD image inventory (SCRUM-304)

PROD release configuration is defined by `config/release/prod-images.json` and
contains exactly seven images: identity-svc, config-svc, citizen-profile-svc,
bff-admin, api-gateway, keycloak, and kafka.
`grpc-headless` is an imageless Kubernetes service, not an image.
The database bootstrap boundary is three migrations: identity, config, and citizen profile.
Their six distinct role credentials are identity-runtime, identity-migration,
config-runtime, config-migration, citizen-runtime, and citizen-migration.
QA retains its full inventory and behavior; do not apply the PROD exclusion there.
Notification and RabbitMQ are excluded from PROD inventory and provisioning.
Review existing Terraform state, resources, secrets, and the exact plan before apply.
This inventory change authorizes no AWS writes or deployment.

## Canonical database bootstrap (SCRUM-307)

Use `./sumak db-bootstrap prod` as the one canonical role/database bootstrap;
do not use `postgresql/bootstrap.sql` or
`scripts/prod/bootstrap_prod_database.sh` as alternate bootstrap paths. The
PROD allowlist is exactly `identity-svc`, `config-svc`, and
`citizen-profile-svc`. Each has its own database and `NOLOGIN` owner, plus
separate migration and runtime login roles. These three service owners use the
existing EKS/service security-group access boundary; the PROD PostgreSQL root
does not add citizen-specific ingress or broaden database ingress.

For any existing migration or runtime role, the bootstrap reads that role's
current secret from Secrets Manager and attempts a non-interactive login to
the owned database with `PGSSLMODE=require` before proceeding with bootstrap
SQL or any secret write. A failed login or unavailable/malformed secret fails
closed: no bootstrap SQL runs, and no secret is created, updated, or rotated.
Do not use `--rotate` to work around a mismatch. Reconcile the role/secret
discrepancy through a separately reviewed and authorized procedure.

New-role secrets are created only for missing roles as part of the explicitly
approved bootstrap operation; existing secrets are not silently replaced.
The database bootstrap retrieves the managed RDS master credential only for
the database session. It never prints credentials. All database connections,
including role preflight, require TLS. This ticket's automated tests use
synthetic credentials and mocks; live PROD login checks, AWS access, plans,
Terraform applies, and deployments are not performed here.

## Before starting

1. Use Git and Docker on Linux with Docker socket access. Run `./sumak` from
   the root of a clean checkout of the approved revision. `up` builds images
   for initial provisioning. For a release to an existing environment, use
   [CD](../../infra/tools/README.md#post-promotion-cd-and-pending-deployments-scrum-294)
   with the same digests verified in QA, after the approved `qa` → `prod` PR.
2. Privately populate root `credentials.env` with temporary PROD Learner Lab
   credentials: `SUMAK_PROD_AWS_ACCOUNT_ID`,
   `SUMAK_PROD_AWS_ACCESS_KEY_ID`, `SUMAK_PROD_AWS_SECRET_ACCESS_KEY`, and
   `SUMAK_PROD_AWS_SESSION_TOKEN`. The profile is `sumak-prod-core`. PROD
   needs only its own four AWS values; do not rely on QA/DEV credentials.
   Never print, commit, paste, or pass credential values in command arguments.
   Refresh expired sessions only through the approved Learner Lab process.
   On first use, run `umask 077` then `cp -n credentials.example credentials.env`;
   uncomment only the
   PROD AWS and Telegram keys and comment out the DEV block. Keep webhook
   values out of this file.
3. Independently confirm the target account, available credit, current
   promotion approval, and change window. `check` verifies STS against the
   declared account before proceeding.
4. n8n and Telegram: `./sumak up prod` provisions everything itself; there is
   nothing to pre-stage and no host AWS profile is needed. Provide the Telegram
   bot token and the synthetic test-chat ID once, as two more lines of
   `credentials.env`: `SUMAK_PROD_TELEGRAM_BOT_TOKEN` and
   `SUMAK_PROD_TELEGRAM_CHAT_ID` (numeric, may start with `-`; both or neither).
   They may be omitted once they are stored in SSM; a value given here replaces
   the stored one. Do not copy another environment's bot or chat. Without them
   the `check` phase stops, before anything is applied, naming the missing keys.
   The host runs in a public subnet of the PROD VPC; a Route 53 private zone
   resolves its `sslip.io` name to the private address, because the application
   subnets have no internet egress.
5. The lab ALB defaults to a self-signed certificate. Its ARN override is
   optional; do not add a certificate key to `credentials.env`.

## Dry-run checkpoint

Preview the phase selection without AWS credentials or calls:

```sh
./sumak up prod --dry-run
```

On a fresh phase state, verify all eight ordered phases are shown as `RUN`:
`check`, `infra`, `images`, `database`, `deploy`, `admin`, `smoke`, `notify`.
Completed phases on a resumed local state appear as skipped. Dry run plans
phases only and does not establish AWS readiness or successful execution.

## Approved bring-up

Only after the necessary PROD infrastructure and release approvals, run:

```sh
./sumak up prod
```

The CLI verifies account identity, asks for one confirmation (type `prod`),
then plans and applies the ordered roots one by one, printing each root's change
counts before applying it (a missing state bucket is created and imported into
`state-backend`). Because this confirmation comes before the plans, review
`./sumak plan prod` first when the state bucket already exists. Right before the
last root (`n8n`) it creates the missing SSM parameters under `/sumak/prod/n8n/`
(four generated values, never rotated; Telegram values from `credentials.env`),
then builds, scans and pushes `n8n`, `n8n-postgres` and `n8n-nginx` to
`sumak/prod/*`, so the host boots with its images present. Existing images are
not rebuilt. Trivy HIGH/CRITICAL findings block the push, except the bundled
libraries of `n8n` (temporary waiver, ADR-0020, review by 2026-12-31). The
phase refuses a tree with uncommitted tracked changes. It then
builds/pushes images by digest, bootstraps databases,
deploys, ensures the synthetic `sumak-admin`, probes readiness, waits up to 15
minutes for n8n to answer over HTTPS and sends a signed synthetic
`UP_COMPLETED` notification. Apply refuses destroy/replace
plans. `--yes` skips the interactive confirmation; it is not an approval
substitute and must only be used for an already-approved run.

Retrieve the admin credential through the AWS Console: select the authorized
PROD account and `us-east-1`, open Secrets Manager, select
`sumak/prod/admin-bootstrap`, and use **Retrieve secret value**. The CLI never
prints the password. Do not store it in shell history, files, logs, Jira, or
other channels. Restrict access. `--rotate-admin` replaces this password and
requires explicit authorization.

The smoke checkpoint requires HTTP 200 at
`https://<prod-alb-dns>/health/ready`; TLS verification is disabled for that
single call because the current certificate is self-signed. This does not
establish production readiness. Notification requires a response matching
the delivery ID with outcome `SENT`; reconcile unknown outcomes before retry.

## Application notifications

`deploy` reads the `webhook_url` output of the PROD `n8n` Terraform state
and the account of the selected credentials, and configures config-svc
and api-gateway with it and the webhook secrets from SSM.
No `NOTIFY_*` variable is needed (`NOTIFY_WEBHOOK_URL` still overrides). If the
`n8n` root is not applied, `deploy` stops before touching the cluster.
`./sumak apply prod` alone never builds images: when they are missing it stops at
the `n8n` root and prints `./sumak images prod --only n8n,n8n-postgres,n8n-nginx`.
The host ignores first-boot script changes, so new n8n image digests do not
reach an existing host (see the n8n deployment notes). Only the notification
workflow is imported; the "Connect with Telegram" workflow is not deployed.

## Local variable files

The CLI passes some values as `TF_VAR_*`, and Terraform silently prefers a
`terraform.tfvars` or `*.auto.tfvars[.json]` file over them. `./sumak up prod` and
`./sumak apply prod` therefore refuse, naming the files, when such a file in a
PROD root sets one of these:

- every root: `account_id`;
- `eks`: `cluster_role_arn`, `node_role_arn`, `private_subnet_ids`, `availability_zones`;
- `bastion`: `existing_running_ec2_count`, `existing_running_vcpu_count`;
- `postgresql`: `vpc_id`, `private_data_subnet_ids`, `identity_service_security_group_id`,
  `config_service_security_group_id`, `admin_security_group_id`;
- `n8n`: `vpc_id`, `subnet_id`, `n8n_image_digests`;
- `alb`: `certificate_arn`, only when `SUMAK_PROD_CERTIFICATE_ARN` is set.

Other operator values (for example `operator_ingress_cidrs` in
`alb/operator.auto.tfvars`) are allowed. The CLI never moves or deletes a file:
move it out of the root, or remove the listed variables, yourself.

## Checkpoints and recovery

Completed phases and commit are recorded in `.sumak/state-prod.json`. Failed
phases are not recorded and halt the sequence. Default rerun resumes at the
first incomplete phase. `--from PHASE` repeats that phase and every following
phase; `--only PHASE` runs just one phase. First inspect actual state and
side-effects before choosing either option. If temporary AWS credentials
expire, refresh them and rerun:

```sh
./sumak up prod
```

For example, a phase-selection dry run is:

```sh
./sumak up prod --only notify --dry-run
```

Never blindly retry `notify`; unknown delivery requires reconciliation.
Preserve phase state unless a reviewed recovery procedure explicitly requires
otherwise.

## Teardown

`down` is destructive and removes PROD data/resources, including all versions
in the Terraform state bucket, ECR images and secrets without a recovery
window. It can exhaust Learner Lab credit. Require separate explicit teardown
approval, verify account identity, and inspect the read-only plan:

```sh
./sumak down prod --dry-run
```

This read-only discovery still requires valid PROD credentials; without them,
the wrapper exits before planning.

After approval, replace the placeholder only with the declared PROD account
ID:

```sh
./sumak down prod --confirm 'REPLACE_WITH_PROD_ACCOUNT_ID'
```

The command checks the declared ID, live STS identity, and
`infra/accounts-map.yaml` if it has a full ID. Stop on any mismatch or
post-teardown tagged-resource leftovers. The CLI refuses `dev` teardown.
After verified teardown, use a fresh checkout or `./sumak up prod --from check`
for the next approved build. Old local checkpoints do not prove resources exist.

## Evidence and limits

Dry-run output is not execution evidence. Record evidence from an approved
live run separately; AWS apply, deploy, database/admin operations, smoke, and
notification against PROD are **NOT_RUN** absent such evidence. Read the
[operator tools overview](../../infra/tools/README.md) and
[n8n runbook](../../integration/n8n/RUNBOOK.md); follow all existing promotion
and reviewer gates.
