# PROD environment operator runbook (SCRUM-295)

This runbook covers only the synthetic PROD environment in its own AWS account
(`sumak-prod-core`, `us-east-1`). PROD infrastructure must be explicitly
approved, and promotion gates/reviewer approval remain mandatory. This is not
an instruction to bypass the `dev` -> `qa` -> `prod` promotion path. Never use
real personal data.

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
   uncomment only the four PROD AWS keys and comment out the DEV block. Keep
   Telegram and webhook values out of this file.
3. Independently confirm the target account, available credit, current
   promotion approval, and change window. `check` verifies STS against the
   declared account before proceeding.
4. Before provisioning the host, pre-stage the existing pinned n8n image
   digests in PROD's own ECR under `sumak/dev-integration/n8n*` (historical
   repository names, never another environment's registry). Prepare
   PROD's own SSM parameters using the existing helpers in
   [the n8n runbook](../../integration/n8n/RUNBOOK.md): four initial
   parameters (PostgreSQL password, encryption key, webhook credential, HMAC
   key), plus Telegram token and fixed synthetic test-chat alias. Use
   `SecureString` for the test-chat ID. Never copy values from QA or DEV.
   Confirm the six environment-scoped values are ready; these steps do not
   provision or populate parameters automatically.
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
`./sumak plan prod` first when the state bucket already exists. It then
builds/pushes images by digest, bootstraps databases,
deploys, ensures the synthetic `sumak-admin`, probes readiness and sends a
signed synthetic `UP_COMPLETED` notification. Apply refuses destroy/replace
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
