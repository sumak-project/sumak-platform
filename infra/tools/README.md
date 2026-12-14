# SUMAK operator tools image (SCRUM-178, slice 1; per environment since SCRUM-182)

## What exists

Slice 1 of `./sumak up dev`. **`./sumak check|plan|apply <dev|qa|prod>` exist.**

### Per environment (SCRUM-182)

Environments are defined in `scripts/sumak/environments.py` (names verified against the Terraform roots):

| env | key prefix | AWS profile | state bucket | Terraform directory | cluster / bastion tag |
| --- | --- | --- | --- | --- | --- |
| `dev` | `SUMAK_DEV` (+ `SUMAK_DEV_INTEGRATION`) | `sumak-dev` (+ `sumak-dev-integration`) | `sumak-dev-tfstate-<account>-us-east-1` | `infra/accounts/sumak-dev/us-east-1/dev` | `sumak-dev` / `sumak-dev-bastion` |
| `qa` | `SUMAK_QA` | `sumak-qa` | `sumak-qa-tfstate-<account>-us-east-1` | `infra/accounts/sumak-qa/us-east-1/qa` | `sumak-qa` / `sumak-qa-bastion` |
| `prod` | `SUMAK_PROD` | `sumak-prod-core` | `sumak-prod-tfstate-<account>-us-east-1` | `infra/accounts/sumak-prod-core/us-east-1/prod` | `sumak-prod` / `sumak-prod-bastion` |

- Each environment reads ONLY its own `SUMAK_<ENV>_*` keys; keys of other environments are ignored and never
  required (a file with only `SUMAK_QA_*` works for `check qa` and fails clearly for `check prod`).
- Only dev has an integration account; qa and prod need just their 4 account keys (`AWS_ACCOUNT_ID`,
  `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`); Telegram keys are optional for them
  (both or none) and mandatory for dev (unchanged).
- `apply <env> --confirm <id>` must equal THAT environment's account id; destroy/replace needs `--allow-destroy`.
- Same 9 ordered roots in every environment. The text below describes dev; qa and prod substitute the table values.

- `./sumak check dev` — read-only verification:
  - parses `credentials.env` at the repo root as plain `KEY=VALUE`
    (never sourced/evaluated; unknown, duplicate, or missing keys are
    rejected; see `credentials.example`; `credentials.env` is git/docker
    ignored and mode-appropriate secrecy is the operator's job);
  - builds `infra/tools/Dockerfile` (base images pinned by tag AND
    digest; Terraform 1.17.2 copied from `hashicorp/terraform`; AWS CLI
    v2 from `amazon/aws-cli`; Python 3 available; nothing is installed
    at runtime);
  - runs `scripts/sumak/cli.py` (Python 3, standard library only)
    inside the container **as the host uid**, with the repo mounted
    **read-only** and `HOME`/`TMPDIR` on a writable tmp dir;
  - writes a temporary AWS config/credentials pair (mode `0600`,
    profiles exactly `sumak-dev` and `sumak-dev-integration`, region
    `us-east-1`, deleted afterwards);
  - verifies **both** accounts first with read-only
    `sts get-caller-identity` against the declared account IDs (the two
    account IDs must differ); any failure stops before any other call;
  - read-only preflight: `LabInstanceProfile` exists in both accounts;
    in `sumak-dev` IAM roles whose names contain `LabEksClusterRole`
    and `LabEksNodeRole` exist; `sumak-dev-integration` has a default
    VPC; informational report whether
    `sumak-{dev|dev-integration}-tfstate-<account>-us-east-1` exists;
  - only read-only AWS calls; **no secret is printed, logged, or passed
    in command arguments**; non-zero exit on any failure.
- `./sumak plan dev` / `./sumak apply dev` — SCRUM-179 part B ordered
  Terraform runner (`scripts/sumak/terraform.py`):
  - both run `./sumak check dev` first and abort on failure;
  - order under `infra/accounts/sumak-dev/us-east-1/dev/`:
    `state-backend, network, network-boundaries, ecr, ecr-platform,
    bastion, eks, admin-access, postgresql`; **`n8n`, `n8n-connectivity`
    and `alb` are NOT included (later slice);**
  - **QA and PROD (SCRUM-285)** run the same core roots plus, in order,
    `alb` and `n8n` for both QA and PROD. The legacy QA peering root
    is excluded. All variables are derived at run
    time (remote state, read-only AWS lookups) and passed only as `TF_VAR_*`
    to the Terraform subprocess, never written to disk. `alb` needs
    `certificate_arn`: export `SUMAK_<QA|PROD>_CERTIFICATE_ARN`; if absent the
    root reports an actionable error (a self-signed certificate comes with
    SCRUM-286). A missing upstream state blocks that root; a failed lookup
    names the root and variables. `apply` still needs `--confirm`/typed
    confirmation and `--allow-destroy` for destructive plans;
  - state bucket `sumak-dev-tfstate-<account>-us-east-1`;
    `apply` creates it if missing for BOTH accounts (and
    `sumak-dev-integration-tfstate-<integration-account>-us-east-1`):
    versioning, SSE-S3, public access block, BucketOwnerEnforced,
    TLS-only `DenyInsecureTransport` policy; **`plan` never writes — if
    the bucket is missing it reports and stops;**
  - every root: `terraform init -reconfigure -lockfile=readonly
    -backend-config=bucket=<derived from declared account>`;
    `TF_DATA_DIR` per account+root under `/repo/.sumak/tf`; writable
    plugin cache `/repo/.sumak/plugin-cache`; **only `.sumak` is
    writable, the repo stays read-only; `apply` refuses local tfvars that
    override derived variables (see `scripts/qa/README.md`);**
  - `TF_VAR_account_id` / `TF_VAR_integration_account_id` exported;
    every required variable without default wired from outputs of
    earlier roots or read-only AWS lookups (LabEks `LabEksClusterRole`/
    `LabEksNodeRole` ARNs, application/data subnets + matching AZ names,
    EKS cluster security group id, bastion SG, bastion observed
    running-instance/vCPU counts **excluding itself**);
  - `plan`: `terraform plan -lock=false -detailed-exitcode`, never
    applies; per-root summary `no-changes / changes / blocked / error`;
    roots whose upstream state is not yet applied are **BLOCKED, not
    success**;
  - `apply`: per root `terraform plan -out`, summary, then applies the
    saved plan; stops at first failure; rerunnable; **refuses and stops
    if any plan destroys or replaces resources unless
    `--allow-destroy`**; plan files only under `.sumak`, never prints
    secrets; requires operator to type `apply <account-id>` once at
    start (or `--confirm <account-id>`); non-tty without the flag
    aborts; `./sumak` passes `-it` only when attached to a tty.
- `./sumak up dev` — **NOT IMPLEMENTED / NOT_RUN.** Slice 1 does not
  bring up any infrastructure; it exits non-zero.

## `./sumak images <dev|qa|prod>` (SCRUM-287)

Builds and pushes every deployable image BY DIGEST to `<account-id>.dkr.ecr.us-east-1.amazonaws.com/sumak/<env>/<name>`
(repositories come from the `ecr` / `ecr-platform` Terraform roots) and writes `.sumak/digests-<env>.json`
(`{name: "sha256:..."}`, merged across `--only` runs). Images: identity-svc, config-svc, citizen-profile-svc,
notification-svc, bff-admin, api-gateway (bundles apps/admin-web, repo-root context), kafka, keycloak
(`infra/images/*`, own context) and `rabbitmq` (pinned upstream mirror, `RABBITMQ_UPSTREAM` in
`scripts/sumak/images.py`). Not included by default: the n8n images (`--only n8n,n8n-postgres,n8n-nginx`; `up`
builds them before the `n8n` root), admin-desktop, mobile.

- Flags: `--only a,b`, `--dry-run` (plan only; no docker/aws calls), `--skip-scan`, `--allow-vulnerable`,
  `--allow-dirty`. Order: STS account check, ECR login (password via stdin, ephemeral `DOCKER_CONFIG`), then per
  image build/pull, `trivy` HIGH,CRITICAL scan, push, digest from the push output.
- Scan failure blocks the push. `--skip-scan` and `--allow-vulnerable` are OFF by default and log WARN.
- Tag is `img-<first 12 of the image id>`: same content, same tag, same digest (idempotent re-runs).
- Builds come from the working tree; the wrapper refuses a tree with modified tracked files unless `--allow-dirty`
  (promote only images built from a clean checkout of the reviewed commit).
- **Known open issue:** the `rabbitmq` mirror still has unresolved HIGH/CRITICAL findings, so its scan fails.
  It needs `--allow-vulnerable` (or `--only` without it) until the pinned version is replaced or a waiver
  (`WAIVED_WITH_ADR`) exists.
- PROD repositories: the PROD `ecr` / `ecr-platform` roots declare all nine repositories (SCRUM-296), matching QA.
- Docker socket trade-off: the wrapper mounts `/var/run/docker.sock` (plus its group) ONLY for `images`.
  Access to that socket is root-equivalent on the host, so the container could start any privileged container.
  The CLI is stdlib code in this repository, mounted read-only, and other subcommands never see the socket.
  Alternative (rootless/remote buildx builder) is not set up. Tool image adds the docker CLI + buildx plugin
  and trivy 0.70.0 (pinned by tag and digest). Trivy cache lives in `.sumak/trivy-cache`.
- Tests: `tests/test_sumak_images.py` (all mocked).

## `./sumak db-bootstrap <qa|prod>` and `./sumak access <env> eks|rds` (SCRUM-289)

Private parts of an environment, reachable from the CLI with no manual steps (`scripts/sumak/access.py`,
`scripts/sumak/db_bootstrap.py`; tests `tests/test_sumak_access.py`, `tests/test_sumak_db_bootstrap.py`, all mocked).

- **Tunnels:** `aws ssm start-session` (`AWS-StartPortForwardingSessionToRemoteHost`) through the bastion found by
  the `Name` tag (`Environment.bastion_name_tag`, running, exactly one) to the EKS API host or the RDS instance
  `rds-core-<env>`. The local port is chosen dynamically (kernel-assigned, retried up to 3 times); the CLI waits until
  it answers and always closes the session (normal exit, exception, SIGINT/SIGTERM).
- **kubeconfig:** written only to `.sumak/kube/<env>/config` (0600, no token: `aws eks get-token` exec plugin) with
  `server=https://127.0.0.1:<port>` and `tls-server-name=<real API host>`; removed when the tunnel closes.
- **`access <env> eks|rds`:** keeps the tunnel open until Ctrl+C and prints only `127.0.0.1:<port>` (and the
  kubeconfig path). The wrapper runs this subcommand with `--network host` so the endpoint is reachable from the host.
- **`db-bootstrap <qa|prod> [--rotate]`:** idempotently creates, for identity-svc, config-svc, citizen-profile-svc and
  notification-svc, `<svc>_owner` (NOLOGIN), `<svc>_migration`, `<svc>_runtime` and database `sumak_<svc>` with the
  grants of the former `bootstrap.sql` (guarded `\gexec` statements, no plain `CREATE ROLE/DATABASE`). Passwords are
  generated per missing role and stored in Secrets Manager as `rds-core-<env>/<svc>-<migration|runtime>` (plain
  string, same names the `scripts/<env>/deploy_*.sh` read; a missing placeholder secret is created with a WARN).
  Existing roles keep their password; only `--rotate` changes them. The RDS master secret is read in memory and given to
  psql via `PGPASSWORD`; generated passwords sit in a 0600 file under tmpfs, deleted afterwards; none appears in argv or
  logs. New roles: secret stored first, then role created; rotation: database first, then secret. `dev` is refused
  (DEV databases are not bootstrapped by this command).
- **Tool image additions (SCRUM-289):** `kubectl` v1.31.4 and `helm` v3.16.4 (copied from official images, tag +
  digest), `postgresql16` client from the Amazon Linux 2023 repositories (GPG-signed; the major version is pinned, the
  minor is not) and `session-manager-plugin` 1.2.707.0 (RPM, sha256 verified at build time).
- **Superseded:** `scripts/qa/bootstrap_qa_database.sh` and `scripts/prod/bootstrap_prod_database.sh` (manual
  tunnel, non-idempotent SQL, PROD with two services only) are kept but superseded by `sumak db-bootstrap`.
- **Limits:** TLS to RDS is `sslmode=require` (encrypted, certificate not verified; the path is the authenticated SSM
  tunnel). Real runs against QA/PROD are NOT_RUN.

## Post-promotion CD and pending deployments (SCRUM-294)

On a promotion merge into `qa` or `prod`, `cd-env.yml` checks temporary repository
secrets `SUMAK_<QA|PROD>_AWS_{ACCESS_KEY_ID,SECRET_ACCESS_KEY,SESSION_TOKEN}`
against the corresponding `SUMAK_<QA|PROD>_AWS_ACCOUNT_ID` variable. A missing
field stays empty, even if another environment has a complete session. Keep
`qa-promotion-approval` and `prod-promotion-approval` protected. PROD additionally
requires `SUMAK_PROD_DEPLOY_ENABLED=true`.

**SKIPPED and pending** means credentials were missing or rejected, not that the
environment was deployed. Refresh all three secrets, then use **Actions → CD
environment → Run workflow** (`workflow_dispatch`) on the exact target branch.
This retries deployment only. A wrong account, unexpected STS failure, stale
revision, missing evidence or failed rollout requires investigation.

The branch tip must correspond to a merged promotion from `dev` to `qa` or `qa`
to `prod`. Keep the source head's unique `promotion-evidence-<sha>` artifact
available with `artifact_digests` keyed by CLI component. The workflow calls
`./sumak deploy --only` for that set; digests must already exist in target ECR.
It pipes credentials via stdin and keeps temporary CLI profiles in tmpfs.
The manual `cd-deploy`, `cd-prod-infra` and `cd-prod-images` workflows also
probe first; image promotion requires both QA and PROD sessions. Live deployment:
`NOT_RUN`. See `tests/test_cd_deploy_workflow.py` and `RTO-DEV-07`.

## `./sumak deploy <qa|prod>` (SCRUM-290)

Rolls the whole application out from `.sumak/digests-<env>.json` (written by `sumak images`) through the SSM
tunnel and kubeconfig of `access.py` (`scripts/sumak/deploy.py`; tests `tests/test_sumak_deploy.py`, all mocked).
It ports `scripts/qa/deploy_qa_{platform,service,edge}.sh` to Python, parameterised by environment (namespace
`sumak-<env>`, registry `<account>.dkr.ecr.us-east-1.amazonaws.com/sumak/<env>/<name>`, `config/<env>`,
`infra/k8s/<env>`). Flags: `--only a,b` (always applied in the fixed order), `--dry-run` (plan only, no AWS or
cluster call; digests and files are still validated), `--skip-wait`.

- **Order:** platform (`kafka`, `rabbitmq`, `keycloak`, `grpc-headless`: in-cluster secrets that only add missing
  keys, realm ConfigMap, manifests, rollouts, Keycloak events-user Job) -> services (`identity-svc`, `config-svc`,
  `citizen-profile-svc`, `notification-svc`: runtime/migration credentials from Secrets Manager
  `rds-core-<env>/<svc>-<runtime|migration>` as written by `db-bootstrap`, ConfigMap, migration Job, chart, restart,
  rollout) -> edge (`bff-admin`, `api-gateway` with the self-signed `api-gateway-tls`; the admin web ships inside
  the api-gateway image). The DB host is read from `rds-core-<env>`.
- **Guards before any cluster change:** required files exist (`infra/k8s/<env>/{kafka,rabbitmq,keycloak,grpc-headless}.yaml`,
  `sumak-<env>-realm.json`, `config/<env>/<component>-values.yaml`), every selected digest matches
  `^sha256:[0-9a-f]{64}$` (otherwise the component is named), STS account equals the credentials account, each image
  digest exists in ECR. References are always `repository@sha256:...` (chart: `image.repository` + `image.digest`).
- **Waits:** `helm --atomic --wait --timeout 10m`, `kubectl rollout status` (5m, Keycloak 7m), Jobs (migration 300s,
  events 240s). The first failure stops the run and names the component plus what had completed. `--skip-wait` drops
  helm wait/atomic and rollout status; Jobs are still awaited because the schema must exist.
- **Secrets:** built in memory and applied through stdin (`kubectl apply -f -`, `patch --patch-file /dev/stdin`);
  never in argv, logs or files. The TLS key/cert come from `openssl req` stdout (added to the tools image).
- **Optional n8n sender:** `NOTIFY_WEBHOOK_URL` (HTTPS), `NOTIFY_AWS_ACCOUNT_ID` and optionally `NOTIFY_AWS_PROFILE`
  (QA/PROD require the selected account and default to its profile; DEV uses `sumak-dev-integration`).
  DEV: absent URL -> skipped with INFO. QA/PROD: an absent URL is read from the `n8n` root's `webhook_url` state output
  and the account defaults to the selected one (no `n8n` state -> the deploy stops). The wrapper passes these by name only.
- **PROD (SCRUM-297):** `config/prod/*-values.yaml` (six components; the zero digest in each file is a placeholder that
  `deploy.py` always overrides with `.sumak/digests-prod.json`) and `infra/k8s/prod/{kafka,rabbitmq,keycloak,grpc-headless}.yaml`
  plus `sumak-prod-realm.json` mirror QA with namespace `sumak-prod`, repositories `sumak/prod/<name>` in the PROD
  account and RabbitMQ vhost `prod`. The PROD realm has no demo users and no `seed_demo_superadmin.sql`; it keeps the
  public `sumak-prod-cli` client and the two service-account clients whose secrets are `${...}` placeholders filled
  from in-cluster generated secrets. First PROD users come from identity-svc. `tests/test_prod_deploy_parity.py` guards
  parity and the absence of QA identifiers. No real run against PROD (NOT_RUN).
- **Limits / NOT_RUN:** no real run against QA or PROD.

## `up` (SCRUM-292)

Operator procedure for QA/PROD prerequisites, approvals, phase checkpoints,
recovery, smoke evidence and destructive teardown: [QA runbook](../../scripts/qa/README.md),
[PROD runbook](../../scripts/prod/README.md), linked from
[account operator entry point](../accounts/README.md). These runbooks do not
authorize AWS writes; live evidence remains NOT_RUN until an approved run.

`./sumak up <qa|prod> [--yes] [--from PHASE] [--only PHASE] [--dry-run] [--rotate-admin]` brings an environment up
from `credentials.env` alone (n8n SSM parameters and images are created before the `n8n` root; Telegram keys are
needed until stored in SSM). `up dev` is not implemented (DEV runs locally). Phases, always in this order: `check`
(credentials/STS), `infra` (ONE confirmation, then plan+apply root by root; destroy is never allowed), `images`,
`database` (db-bootstrap), `deploy`, `admin`, `smoke`, `notify`.

- State: `.sumak/state-<env>.json` records each completed phase (timestamp, commit). A re-run skips completed phases;
  `--from PHASE` redoes that phase and all later ones, `--only PHASE` runs just that one, `--dry-run` prints the plan.
- A failed phase stops the run, records nothing and prints the resume command (`./sumak up <env>`). Expired AWS
  credentials: refresh `credentials.env`, then rerun `./sumak up <env>`; finished phases are kept.
- `infra` asks you to type the environment name once, before any plan or write. Without a TTY it refuses unless
  `--yes` is given. It creates a missing state bucket and imports it (and its policy) into the `state-backend` root.
- `admin`: first administrator `sumak-admin` (synthetic). The generated password lives only in Secrets Manager
  `sumak/<env>/admin-bootstrap` (kept on re-runs; `--rotate-admin` replaces it); it is never printed, logged or put in
  argv/state. The Keycloak user is created via `kubectl exec ... kcadm.sh create users -f -` and the identity-svc rows
  (`identity_account` STAFF/ACTIVE + `role_assignment` SUPER_ADMINISTRATOR) via psql on stdin, mirroring
  `infra/k8s/qa/seed_demo_superadmin.sql`. Retrieve it privately in the selected account's Secrets Manager console.
- `smoke`: GET `https://<alb-dns>/health/ready` (self-signed certificate accepted for this call only, WARN logged),
  retries with backoff up to ~5 min, then prints `https://<alb-dns>/` and the admin secret name.
- `notify` sends a signed synthetic `UP_COMPLETED` to the tagged instance's HTTPS `sslip.io` endpoint.
  Only n8n resolves the `SPRINT1_TEST_CHAT` alias. Require matching `SENT`; reconcile unknown outcomes before
  `--only notify`. See the [n8n runbook](../../integration/n8n/RUNBOOK.md).
- NOT_RUN: nothing here has run against real AWS, Keycloak or RDS. Full runbook: SCRUM-295.

## PROD first-admin credential input (SCRUM-308)

For `SUMAK_DEPLOY_STDIN=1 ./sumak up prod --only admin`, the `KEY=VALUE` credential input
must be supplied to stdin from memory, not typed into a command, echoed, saved to a file, or placed in shell history.
The wrapper uses a private temporary `HOME` on verified `/dev/shm` and reopens its mode-0600 `session.env`
across PROD phases. AWS profiles, database bootstrap files and AWS CLI JSON input go to a private tmpfs
directory (owned by the running user, mode 0700), which the wrapper mounts in the container as
`XDG_RUNTIME_DIR` (`/run/sumak`); shared directories are never used. The wrapper cleans up on exit, including command failure. Missing tmpfs blocks execution; there
is no persistent-disk or `credentials.env` fallback. Live PROD validation: **NOT_RUN**.

## Host requirements

Git and Docker only. No AWS CLI, Terraform, or Python on the host.

```bash
cp credentials.example credentials.env   # then fill in values
./sumak check dev
```

`check` validation evidence for this slice is `scripts/sumak/cli.py`
unit tests (`tests/test_sumak_cli.py`, no network, fake AWS runner) and
`docker build -f infra/tools/Dockerfile -t sumak-tools .`.

## `./sumak down <qa|prod> --confirm <account-id> [--dry-run]` (SCRUM-293)

Tears an environment down. Without a `--confirm` equal to the declared account id, the live STS account and
`infra/accounts-map.yaml`, it refuses and changes nothing; `--dry-run` only lists what would be removed (needs no
`--confirm`). dev is never torn down by the CLI. Order: delete Kubernetes LoadBalancer Services and PVCs through the SSM
tunnel, lift ALB/RDS deletion protection, `terraform destroy` the roots in reverse order, then the AWS CLI removes what
Terraform cannot (`prevent_destroy` on state-backend, network, ecr, ecr-platform): leftover load balancers, ENIs and
security groups, ECR repositories (`--force`), `sumak/<env>/*` secrets (no recovery window), NAT/endpoints/VPC and the
state bucket (all versions). It ends with a tagging-API scan (Project=SUMAK, Environment=<env>); leftovers give exit 1.
KMS keys can only be scheduled for deletion by AWS and are not counted. Real run: NOT_RUN until approved; synthetic data only.
