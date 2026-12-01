# SUMAK operator tools image (SCRUM-178, slice 1)

## What exists

Slice 1 of `./sumak up dev`. **Only `./sumak check dev` exists.**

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
