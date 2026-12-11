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
    `alb` and `n8n-connectivity` (QA) or `alb` and `n8n` (PROD); QA has no
    `n8n` root and PROD no `n8n-connectivity`. All variables are derived at run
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
    writable, the repo stays read-only; no local `*.auto.tfvars`;**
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

## `up` status

`up` is **NOT_RUN** (not implemented yet); later slices will bring up
the whole DEV infrastructure from a fresh clone.

## Host requirements

Git and Docker only. No AWS CLI, Terraform, or Python on the host.

```bash
cp credentials.example credentials.env   # then fill in values
./sumak check dev
```

`check` validation evidence for this slice is `scripts/sumak/cli.py`
unit tests (`tests/test_sumak_cli.py`, no network, fake AWS runner) and
`docker build -f infra/tools/Dockerfile -t sumak-tools .`.
