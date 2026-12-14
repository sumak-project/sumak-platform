# Account map (SCRUM-242)

Learner Lab accounts rotate, so account IDs live in **one file**:
`infra/accounts-map.yaml`.

To move an environment to another account:

1. Edit `accountId` of the account in `infra/accounts-map.yaml`.
2. `python3 infra/accounts/sync_accounts.py apply --env <qa|prod>` rewrites
   `allowed_account_ids`, state bucket names, role ARNs, ECR registries and the
   account guards of the deploy scripts. Cross-account references to other mapped
   accounts (for example the n8n account) are kept.
3. `python3 infra/accounts/sync_accounts.py check` (also run by
   `python3 -m unittest discover -s tests`) fails when any literal disagrees.
4. Update the GitHub variable `SUMAK_<ENV>_AWS_ACCOUNT_ID` and the credentials
   secrets (never in git), then run Terraform `state-backend` for the new account.
   Terraform apply needs explicit human approval.

Not covered on purpose: `operator.auto.tfvars` (untracked operator input such as
the ACM certificate ARN, which must be re-imported in the new account) and
historical files in `infra/evidence/`. QA and PROD are wired (`ENVS` in
`sync_accounts.py`). DEV is not: its map entry is masked (`****9751`), so the
loader skips it. The script logs one JSON object per line (logging standard).

## Environment operator runbooks (SCRUM-295)

- [QA bring-up and teardown](../../scripts/qa/README.md)
- [PROD bring-up and teardown](../../scripts/prod/README.md)

These require explicit approval and use synthetic data only. They do not
authorize live AWS operations. AWS/live evidence remains **NOT_RUN** absent an
approved run with verifiable evidence.
