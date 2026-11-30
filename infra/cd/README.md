# CD deploy (SCRUM-59)

Manual workflow `.github/workflows/cd-deploy.yml`: validates the request, runs the tests, then upgrades an
existing Helm release to an immutable ECR digest. The runner reaches the private EKS API through an SSM
port-forward on the environment bastion: no manual tunnel, no self-hosted runner, no IAM or `aws-auth` change.
(`ssm send-command` was not used: bastions lack Helm, kubectl, internet access and a cluster role mapping.)

```bash
gh workflow run cd-deploy.yml --ref dev -f environment=dev -f service=identity-svc \
  -f image_digest=sha256:<64 hex> -f authorization=DEPLOY-DEV
```

## Prerequisites

- Bastion `sumak-<env>-bastion` running.
- Current lab credentials in the `SUMAK_<ENV>_AWS_*` GitHub secrets and `vars.SUMAK_<ENV>_AWS_ACCOUNT_ID`.
- Digest present in ECR `sumak/<env>/<service>`; Helm release already installed.
- QA waits for `ldalomoto`, PROD for `JuanGuevara90` (environment approvals).

## Limits

- No database migrations, ConfigMaps, Secrets or first bring-up: use `scripts/<env>/deploy_*.sh`.
- The chart and values come from the selected Git ref; promotion of the digest between ECR registries is separate.
- PROD is disabled (`SUMAK_PROD_DEPLOY_ENABLED` unset) and `config/prod` has no service values yet.
- A replacement AWS account needs new secrets, account variables and account IDs in values, scripts and Terraform.
